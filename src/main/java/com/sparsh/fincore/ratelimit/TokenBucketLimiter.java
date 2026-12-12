package com.sparsh.fincore.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Each client has a bucket that holds up to `capacity` tokens and gains tokens steadily, enough to refill from empty
 * to full in `window`. A request takes one token; no token, no request. So a client can burst up to `capacity`
 * at once, and over the long run is held to capacity per window, with no "double the limit at a window edge" that a
 * fixed window allows (decision 0033). Two numbers explain it: the capacity is the biggest burst, the refill is the
 * long-run average.
 * <p>
 * Memory is bounded exactly as in FixedWindowLimiter: at most `maxKeys` clients; when full, buckets that have been
 * idle long enough to be full again (identical to a brand-new bucket, so nothing is lost by forgetting them) are
 * dropped, at most once a second; if it is still full, any NEW client shares one overflow bucket.
 * <p>
 * The state lives in this process: with several instances each enforces the limit separately. Replace this class
 * with a shared-store implementation of RateLimiter when a global limit is needed.
 */
public final class TokenBucketLimiter implements RateLimiter {

    private static final String OVERFLOW_KEY = "\u0000overflow";

    private static final class Bucket {
        double tokens;
        long lastMillis;
    }

    private final int capacity;
    private final long windowMillis;
    private final int maxKeys;
    private final Clock clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastEviction = new AtomicLong();

    public TokenBucketLimiter(int capacity, Duration window, int maxKeys, Clock clock) {
        if (capacity < 1 || window.isZero() || window.isNegative() || maxKeys < 1) {
            throw new IllegalArgumentException("capacity, window and maxKeys must be positive");
        }
        this.capacity = capacity;
        this.windowMillis = window.toMillis();
        this.maxKeys = maxKeys;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String key) {
        long now = clock.millis();
        String effectiveKey = key;
        if (buckets.size() >= maxKeys && !buckets.containsKey(key)) {
            evictIdle(now);
            if (buckets.size() >= maxKeys) {
                effectiveKey = OVERFLOW_KEY;
            }
        }
        Decision[] result = new Decision[1];
        buckets.compute(effectiveKey, (k, existing) -> {
            Bucket bucket = existing;
            if (bucket == null) {
                bucket = new Bucket();
                bucket.tokens = capacity;
                bucket.lastMillis = now;
            }
            // Multiply before dividing, so a whole number of tokens is exact (2000 ms of a 10 s window is 1.0).
            double refilled = Math.max(0, now - bucket.lastMillis) * (double) capacity / windowMillis;
            bucket.tokens = Math.min(capacity, bucket.tokens + refilled);
            bucket.lastMillis = now;

            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                result[0] = new Decision(true, 0, capacity, (int) Math.floor(bucket.tokens),
                        secondsFor(capacity - bucket.tokens));
            } else {
                result[0] = new Decision(false, Math.max(1, secondsFor(1 - bucket.tokens)), capacity, 0,
                        secondsFor(capacity - bucket.tokens));
            }
            return bucket;
        });
        return result[0];
    }

    @Override
    public int trackedKeys() {
        return buckets.size();
    }

    /** Whole seconds (rounded up) the bucket needs to gain this many tokens. */
    private long secondsFor(double tokensNeeded) {
        double millis = tokensNeeded * windowMillis / capacity;
        return (long) Math.ceil(millis / 1_000.0);
    }

    private void evictIdle(long now) {
        long last = lastEviction.get();
        if (now - last < 1_000 || !lastEviction.compareAndSet(last, now)) {
            return;
        }
        buckets.values().removeIf(b -> now - b.lastMillis >= windowMillis);
    }
}
