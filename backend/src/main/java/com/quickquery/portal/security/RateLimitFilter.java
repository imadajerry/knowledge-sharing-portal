package com.quickquery.portal.security;

import com.quickquery.portal.config.QuickQueryProperties;
import com.quickquery.portal.model.ApiUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-minute limits on the endpoints worth abusing: login/register (password guessing, keyed by
 * client IP) and the AI endpoints (each call spends Gemini quota, keyed by user).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
  /** POST endpoints that call the AI model. */
  private static final Pattern AI_PATHS = Pattern.compile(
      "^/api/(conversations/[^/]+/messages(/stream)?"
          + "|subjects/[^/]+/analytics/insights"
          + "|subjects/[^/]+/quizzes"
          + "|subjects/[^/]+/syllabi"
          + "|(subjects/[^/]+/)?syllabi/[^/]+/regenerate)$");

  private final RateLimiter authLimiter;
  private final RateLimiter aiLimiter;

  public RateLimitFilter(QuickQueryProperties properties) {
    this.authLimiter = new RateLimiter(properties.authRateLimitPerMinute(), 60_000);
    this.aiLimiter = new RateLimiter(properties.aiRateLimitPerMinute(), 60_000);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    if ("POST".equals(request.getMethod())) {
      if (path.equals("/api/auth/login") || path.equals("/api/auth/register")) {
        if (!authLimiter.tryAcquire("ip:" + request.getRemoteAddr())) {
          reject(response, authLimiter.retryAfterSeconds("ip:" + request.getRemoteAddr()),
              "Too many sign-in attempts. Please wait a minute and try again.");
          return;
        }
      } else if (AI_PATHS.matcher(path).matches()) {
        String key = userKey(request);
        if (!aiLimiter.tryAcquire(key)) {
          reject(response, aiLimiter.retryAfterSeconds(key),
              "You're sending AI requests too quickly. Please wait a minute and try again.");
          return;
        }
      }
    }
    chain.doFilter(request, response);
  }

  private static String userKey(HttpServletRequest request) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.getPrincipal() instanceof ApiUser user) {
      return "user:" + user.id();
    }
    return "ip:" + request.getRemoteAddr();
  }

  private static void reject(HttpServletResponse response, long retryAfter, String message) throws IOException {
    response.setStatus(429);
    response.setHeader("Retry-After", Long.toString(retryAfter));
    response.setContentType("application/json");
    response.getWriter().write("{\"status\":429,\"message\":\"" + message + "\"}");
  }
}
