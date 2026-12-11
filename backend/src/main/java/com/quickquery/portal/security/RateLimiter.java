package com.quickquery.portal.security;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Fixed-window counter per key, kept in memory. Good enough for a single backend instance;
 * move to Redis or the database if the backend is ever scaled out to several instances.
 */
public class RateLimiter {
  private static final int MAX_KEYS = 50_000;

  private final int limit;
  private final long windowMillis;
  private final LongSupplier clock;
  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

  public RateLimiter(int limit, long windowMillis) {
    this(limit, windowMillis, System::currentTimeMillis);
  }

  RateLimiter(int limit, long windowMillis, LongSupplier clock) {
    this.limit = limit;
    this.windowMillis = windowMillis;
    this.clock = clock;
  }

  /** Records one request for {@code key}; false when the key is over its limit. A limit of 0 or less disables limiting. */
  public boolean tryAcquire(String key) {
    if (limit <= 0) return true;
    long now = clock.getAsLong();
    if (windows.size() > MAX_KEYS) {
      windows.values().removeIf(w -> now - w.start >= windowMillis);
    }
    Window w = windows.compute(key, (k, old) -> {
      if (old == null || now - old.start >= windowMillis) return new Window(now, 1);
      return new Window(old.start, old.count + 1);
    });
    return w.count <= limit;
  }

  public long retryAfterSeconds(String key) {
    Window w = windows.get(key);
    if (w == null) return 0;
    long remaining = windowMillis - (clock.getAsLong() - w.start);
    return Math.max(1, (remaining + 999) / 1000);
  }

  private record Window(long start, int count) {}
}
