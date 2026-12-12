package com.sparsh.fincore.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class TokenBucketLimiterTest {

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final TestClock clock = new TestClock();

    private TokenBucketLimiter limiter(int capacity, Duration window, int maxKeys) {
        return new TokenBucketLimiter(capacity, window, maxKeys, clock);
    }

    @Test
    void aFullBucketAllowsABurstOfExactlyItsCapacity_thenRefuses() {
        TokenBucketLimiter limiter = limiter(5, Duration.ofSeconds(10), 100);

        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire("a").allowed()).as("request %d", i + 1).isTrue();
        }
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();
    }

    @Test
    void tokensComeBackSteadily_oneEveryWindowOverCapacity() {
        TokenBucketLimiter limiter = limiter(5, Duration.ofSeconds(10), 100);   // 1 token every 2 seconds
        for (int i = 0; i < 5; i++) {
            limiter.tryAcquire("a");
        }

        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryAcquire("a").allowed()).as("half a token is not enough").isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryAcquire("a").allowed()).as("one full token after 2 s").isTrue();
        assertThat(limiter.tryAcquire("a").allowed()).as("and it is gone again").isFalse();
    }

    @Test
    void retryAfterIsTheTimeUntilOneTokenExists_roundedUp() {
        TokenBucketLimiter limiter = limiter(5, Duration.ofSeconds(10), 100);
        for (int i = 0; i < 5; i++) {
            limiter.tryAcquire("a");
        }

        assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(2);
        clock.advance(Duration.ofMillis(500));
        assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(2);   // 1.5 s left, rounded up
        clock.advance(Duration.ofMillis(1400));
        assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(1);   // 0.1 s left, never 0
    }

    @Test
    void theWindowEdgeBurstOfAFixedWindowDoesNotHappen() {
        // The same traffic that lets a fixed window pass twice the limit in 1.5 seconds.
        TokenBucketLimiter limiter = limiter(5, Duration.ofSeconds(10), 100);
        clock.advance(Duration.ofSeconds(9));
        int firstBurst = burst(limiter, 5);
        clock.advance(Duration.ofMillis(1500));
        int secondBurst = burst(limiter, 5);

        assertThat(firstBurst).isEqualTo(5);
        assertThat(secondBurst).isZero();   // only 0.75 of a token has come back
    }

    private int burst(TokenBucketLimiter limiter, int requests) {
        int allowed = 0;
        for (int i = 0; i < requests; i++) {
            if (limiter.tryAcquire("a").allowed()) {
                allowed++;
            }
        }
        return allowed;
    }

    @Test
    void theBucketNeverHoldsMoreThanItsCapacity_howeverLongTheClientWasQuiet() {
        TokenBucketLimiter limiter = limiter(3, Duration.ofSeconds(10), 100);
        limiter.tryAcquire("a");
        clock.advance(Duration.ofDays(1));

        assertThat(burst(limiter, 10)).isEqualTo(3);
    }

    @Test
    void everyAnswerReportsTheLimit_theRemainingAllowance_andTheTimeUntilFullAgain() {
        TokenBucketLimiter limiter = limiter(4, Duration.ofSeconds(8), 100);   // one token per 2 seconds

        RateLimiter.Decision first = limiter.tryAcquire("a");
        assertThat(first.limit()).isEqualTo(4);
        assertThat(first.remaining()).isEqualTo(3);
        assertThat(first.resetSeconds()).isEqualTo(2);   // 1 token missing

        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        RateLimiter.Decision refused = limiter.tryAcquire("a");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.remaining()).isZero();
        assertThat(refused.resetSeconds()).isEqualTo(8);   // empty: the whole window
    }

    @Test
    void keysHaveTheirOwnBuckets() {
        TokenBucketLimiter limiter = limiter(1, Duration.ofSeconds(60), 100);

        assertThat(limiter.tryAcquire("a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();
        assertThat(limiter.tryAcquire("b").allowed()).isTrue();
    }

    @Test
    void memoryIsBounded_idleBucketsAreForgotten_andWhenFullNewKeysShareOneBucket() {
        TokenBucketLimiter limiter = limiter(1, Duration.ofSeconds(60), 3);
        limiter.tryAcquire("a");
        limiter.tryAcquire("b");
        limiter.tryAcquire("c");
        assertThat(limiter.trackedKeys()).isEqualTo(3);

        assertThat(limiter.tryAcquire("d").allowed()).isTrue();     // the shared overflow bucket's one token
        assertThat(limiter.tryAcquire("e").allowed()).isFalse();    // other new clients are limited together
        assertThat(limiter.trackedKeys()).isEqualTo(4);             // 3 clients plus the overflow bucket
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();    // a tracked client keeps its own bucket

        clock.advance(Duration.ofSeconds(61));                      // every bucket is full again: all can be dropped
        assertThat(limiter.tryAcquire("g").allowed()).isTrue();
        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }

    @Test
    void underConcurrency_exactlyTheCapacityGetsThrough() throws Exception {
        int capacity = 50;
        TokenBucketLimiter limiter = limiter(capacity, Duration.ofMinutes(10), 100);
        int threads = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return limiter.tryAcquire("same").allowed();
            }));
        }
        go.countDown();
        int allowed = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) {
                allowed++;
            }
        }
        pool.shutdownNow();

        assertThat(allowed).isEqualTo(capacity);
    }

    @Test
    void ofTwoChecksTheTighterOneIsReported() {
        RateLimiter.Decision roomy = new RateLimiter.Decision(true, 0, 120, 100, 5);
        RateLimiter.Decision tight = new RateLimiter.Decision(true, 0, 30, 2, 40);
        RateLimiter.Decision refused = new RateLimiter.Decision(false, 9, 30, 0, 40);

        assertThat(RateLimiter.Decision.tighter(roomy, tight)).isSameAs(tight);
        assertThat(RateLimiter.Decision.tighter(tight, roomy)).isSameAs(tight);
        assertThat(RateLimiter.Decision.tighter(roomy, refused)).isSameAs(refused);
    }

    @Test
    void nonsenseSettingsAreRefused() {
        assertThatThrownBy(() -> limiter(0, Duration.ofSeconds(1), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter(1, Duration.ZERO, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter(1, Duration.ofSeconds(1), 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
