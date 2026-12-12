package com.sparsh.fincore.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * "At most `limit` requests per `window` for each key" (a key is an IP address or a user id), kept in memory.
 * <p>
 * Fixed windows: the count starts at the first request and resets once the window has passed. A client can
 * therefore use up to twice the limit across a window boundary. That is fine for abuse protection, and the
 * alternatives (sliding log, token bucket) cost more memory or more code for no benefit here.
 * <p>
 * Memory is bounded. An attacker who can pick the key (many IPv6 addresses, say) must not be able to fill the heap,
 * so at most `maxKeys` are tracked. When the map is full, expired windows are dropped (at most once a second, so
 * a full map cannot be used to burn CPU); if it is still full, any NEW key shares one common "overflow" window.
 * Under such an attack unknown clients are limited together, which is the safe way round.
 * <p>
 * The state lives in this process. With several instances each one enforces the limit on its own, so the effective
 * limit is (limit x instances). The login lockout, which guards passwords, is in the database for that reason.
 */
public final class FixedWindowLimiter implements RateLimiter {

    private static final String OVERFLOW_KEY = "\u0000overflow";

    private static final class Window {
        long startMillis;
        int count;
    }

    private final int limit;
    private final long windowMillis;
    private final int maxKeys;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong lastEviction = new AtomicLong();

    public FixedWindowLimiter(int limit, Duration window, int maxKeys, Clock clock) {
        if (limit < 1 || window.isZero() || window.isNegative() || maxKeys < 1) {
            throw new IllegalArgumentException("limit, window and maxKeys must be positive");
        }
        this.limit = limit;
        this.windowMillis = window.toMillis();
        this.maxKeys = maxKeys;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String key) {
        long now = clock.millis();
        String effectiveKey = key;
        if (windows.size() >= maxKeys && !windows.containsKey(key)) {
            evictExpired(now);
            if (windows.size() >= maxKeys) {
                effectiveKey = OVERFLOW_KEY;
            }
        }
        Decision[] result = new Decision[1];
        windows.compute(effectiveKey, (k, w) -> {
            Window window = w;
            if (window == null || now - window.startMillis >= windowMillis) {
                window = new Window();
                window.startMillis = now;
            }
            long untilReset = secondsAtLeastOne(window.startMillis + windowMillis - now);
            if (window.count < limit) {
                window.count++;
                result[0] = new Decision(true, 0, limit, limit - window.count, untilReset);
            } else {
                result[0] = new Decision(false, untilReset, limit, 0, untilReset);
            }
            return window;
        });
        return result[0];
    }

    @Override
    public int trackedKeys() {
        return windows.size();
    }

    private void evictExpired(long now) {
        long last = lastEviction.get();
        if (now - last < 1_000 || !lastEviction.compareAndSet(last, now)) {
            return;
        }
        windows.values().removeIf(w -> now - w.startMillis >= windowMillis);
    }

    private static long secondsAtLeastOne(long millis) {
        return Math.max(1, (millis + 999) / 1_000);
    }
}
