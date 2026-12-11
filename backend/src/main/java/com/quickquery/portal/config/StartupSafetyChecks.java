package com.quickquery.portal.config;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a production deployment with an insecure JWT secret, and warns in development.
 * A guessable secret lets anyone mint a token for any account, including admins.
 */
@Component
public class StartupSafetyChecks {
  private static final Logger log = LoggerFactory.getLogger(StartupSafetyChecks.class);
  static final int MIN_SECRET_BYTES = 32;

  public StartupSafetyChecks(QuickQueryProperties properties) {
    String problem = jwtSecretProblem(properties.jwtSecret());
    if (problem == null) return;
    if (properties.isProduction()) {
      throw new IllegalStateException("Refusing to start in production: " + problem
          + " Set JWT_SECRET to a random value of at least " + MIN_SECRET_BYTES + " characters.");
    }
    log.warn("JWT secret check: {} This is fine for local development only.", problem);
  }

  static String jwtSecretProblem(String secret) {
    if (secret == null || secret.isBlank()) return "JWT_SECRET is not set.";
    if (QuickQueryProperties.DEV_JWT_SECRET.equals(secret)) return "JWT_SECRET is the built-in development default.";
    if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) return "JWT_SECRET is shorter than " + MIN_SECRET_BYTES + " bytes.";
    return null;
  }
}
