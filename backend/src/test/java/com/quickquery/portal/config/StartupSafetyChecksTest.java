package com.quickquery.portal.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class StartupSafetyChecksTest {

  private static QuickQueryProperties props(String secret, String env, Boolean seed) {
    return new QuickQueryProperties(secret, 3600, "uploads", "", "m", "u", "m", "e", "e", "*", env, "", seed, 10, 20, null, null);
  }

  @Test
  void productionRefusesWeakOrDefaultSecret() {
    assertThrows(IllegalStateException.class, () -> new StartupSafetyChecks(props(QuickQueryProperties.DEV_JWT_SECRET, "production", null)));
    assertThrows(IllegalStateException.class, () -> new StartupSafetyChecks(props("short", "production", null)));
    assertThrows(IllegalStateException.class, () -> new StartupSafetyChecks(props("", "production", null)));
    assertDoesNotThrow(() -> new StartupSafetyChecks(props("x".repeat(40), "production", null)));
  }

  @Test
  void developmentOnlyWarns() {
    assertDoesNotThrow(() -> new StartupSafetyChecks(props(QuickQueryProperties.DEV_JWT_SECRET, "development", null)));
    assertNotNull(StartupSafetyChecks.jwtSecretProblem(QuickQueryProperties.DEV_JWT_SECRET));
    assertNull(StartupSafetyChecks.jwtSecretProblem("y".repeat(32)));
  }

  @Test
  void demoDataIsOffInProductionUnlessForced() {
    assertTrue(props("s", "development", null).shouldSeedDemoData());
    assertFalse(props("s", "production", null).shouldSeedDemoData());
    assertTrue(props("s", "production", true).shouldSeedDemoData());
  }
}
