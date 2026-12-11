package com.quickquery.portal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "quickquery")
public record QuickQueryProperties(
    String jwtSecret,
    long tokenTtlSeconds,
    String uploadDir,
    String geminiApiKey,
    String geminiModel,
    String ollamaUrl,
    String ollamaModel,
    String geminiEmbeddingModel,
    String ollamaEmbeddingModel,
    String corsOrigins,
    /** "production" turns on startup safety checks and turns off demo data. */
    String environment,
    /** Comma-separated emails of existing accounts to promote to admin at startup. */
    String adminEmails,
    /** Seed demo users and subjects into an empty database. Defaults to on outside production. */
    Boolean seedDemoData,
    /** Max login/register attempts per client IP per minute. */
    int authRateLimitPerMinute,
    /** Max AI requests (chat, insights, generation) per user per minute. */
    int aiRateLimitPerMinute,
    /** Gemini API base URL (override only for proxies or tests). */
    String geminiBaseUrl,
    /** Optional Ollama vision model (e.g. llava) for reading images when Gemini is not configured. */
    String ollamaVisionModel
) {
  public String geminiBaseUrlOrDefault() {
    return geminiBaseUrl == null || geminiBaseUrl.isBlank() ? "https://generativelanguage.googleapis.com" : geminiBaseUrl;
  }

  public static final String DEV_JWT_SECRET = "change-this-development-secret-at-least-32-characters";

  public boolean isProduction() {
    return "production".equalsIgnoreCase(environment == null ? "" : environment.trim());
  }

  public boolean shouldSeedDemoData() {
    return seedDemoData != null ? seedDemoData : !isProduction();
  }
}
