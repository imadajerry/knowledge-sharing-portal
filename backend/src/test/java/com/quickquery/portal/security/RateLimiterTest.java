package com.quickquery.portal.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

  @Test
  void blocksOverLimitAndResetsAfterWindow() {
    AtomicLong now = new AtomicLong(1_000);
    RateLimiter limiter = new RateLimiter(3, 60_000, now::get);

    assertTrue(limiter.tryAcquire("a"));
    assertTrue(limiter.tryAcquire("a"));
    assertTrue(limiter.tryAcquire("a"));
    assertFalse(limiter.tryAcquire("a"), "4th request in the window is rejected");
    assertTrue(limiter.tryAcquire("b"), "other keys are unaffected");

    now.addAndGet(30_000);
    assertEquals(30, limiter.retryAfterSeconds("a"));

    now.addAndGet(30_000);
    assertTrue(limiter.tryAcquire("a"), "a new window starts after a minute");
  }

  @Test
  void zeroLimitDisablesLimiting() {
    RateLimiter limiter = new RateLimiter(0, 60_000);
    for (int i = 0; i < 100; i++) assertTrue(limiter.tryAcquire("a"));
  }
}
