package com.sparsh.fincore.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class FixedWindowLimiterTest {

    /** A clock the test moves by hand. */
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

    private FixedWindowLimiter limiter(int limit, Duration window, int maxKeys) {
        return new FixedWindowLimiter(limit, window, maxKeys, clock);
    }

    @Test
    void allowsExactlyTheLimit_thenRefuses_andSaysHowLongToWait() {
        FixedWindowLimiter limiter = limiter(3, Duration.ofSeconds(60), 100);

        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("a").allowed()).as("request %d", i + 1).isTrue();
        }
        clock.advance(Duration.ofSeconds(20));
        RateLimiter.Decision refused = limiter.tryAcquire("a");

        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(40);   // 60 seconds window, 20 already used
        assertThat(refused.limit()).isEqualTo(3);
        assertThat(refused.remaining()).isZero();
        assertThat(refused.resetSeconds()).isEqualTo(40);
    }

    @Test
    void everyAnswerSaysHowManyRequestsAreLeft() {
        FixedWindowLimiter limiter = limiter(3, Duration.ofSeconds(60), 100);

        assertThat(limiter.tryAcquire("a").remaining()).isEqualTo(2);
        assertThat(limiter.tryAcquire("a").remaining()).isEqualTo(1);
        assertThat(limiter.tryAcquire("a").remaining()).isZero();
    }

    @Test
    void aRefusedRequestDoesNotExtendTheWait() {
        FixedWindowLimiter limiter = limiter(1, Duration.ofSeconds(10), 100);
        limiter.tryAcquire("a");

        clock.advance(Duration.ofSeconds(4));
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        clock.advance(Duration.ofSeconds(4));

        assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(2);
    }

    @Test
    void theWindowResets_afterItHasPassed() {
        FixedWindowLimiter limiter = limiter(2, Duration.ofSeconds(60), 100);
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();

        clock.advance(Duration.ofSeconds(60));

        assertThat(limiter.tryAcquire("a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();
    }

    @Test
    void keysAreIndependent() {
        FixedWindowLimiter limiter = limiter(1, Duration.ofSeconds(60), 100);

        assertThat(limiter.tryAcquire("a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();
        assertThat(limiter.tryAcquire("b").allowed()).isTrue();
    }

    @Test
    void retryAfterIsNeverZero() {
        FixedWindowLimiter limiter = limiter(1, Duration.ofMillis(1500), 100);
        limiter.tryAcquire("a");
        clock.advance(Duration.ofMillis(1499));

        assertThat(limiter.tryAcquire("a").retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void memoryIsBounded_expiredKeysAreDropped_andWhenFullNewKeysShareOneWindow() {
        FixedWindowLimiter limiter = limiter(1, Duration.ofSeconds(60), 3);
        limiter.tryAcquire("a");
        limiter.tryAcquire("b");
        limiter.tryAcquire("c");
        assertThat(limiter.trackedKeys()).isEqualTo(3);

        // Full, and nothing has expired: new clients share the overflow window, so the map does not grow...
        assertThat(limiter.tryAcquire("d").allowed()).isTrue();
        assertThat(limiter.trackedKeys()).isEqualTo(4);   // 3 clients plus the one shared overflow entry
        assertThat(limiter.tryAcquire("e").allowed()).isFalse();   // ...and they are limited together
        assertThat(limiter.tryAcquire("f").allowed()).isFalse();
        assertThat(limiter.trackedKeys()).isEqualTo(4);

        // A client that is already tracked keeps its own window.
        assertThat(limiter.tryAcquire("a").allowed()).isFalse();

        // Once the windows have passed, the dead entries are removed and real keys are tracked again.
        clock.advance(Duration.ofSeconds(61));
        assertThat(limiter.tryAcquire("g").allowed()).isTrue();
        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }

    @Test
    void underConcurrency_exactlyTheLimitGetsThrough() throws Exception {
        int limit = 50;
        FixedWindowLimiter limiter = limiter(limit, Duration.ofMinutes(10), 100);
        int threads = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Boolean> task = () -> {
                go.await();
                return limiter.tryAcquire("same").allowed();
            };
            results.add(pool.submit(task));
        }
        go.countDown();
        int allowed = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) {
                allowed++;
            }
        }
        pool.shutdownNow();

        assertThat(allowed).isEqualTo(limit);
    }

    @Test
    void nonsenseSettingsAreRefused() {
        assertThatThrownBy(() -> limiter(0, Duration.ofSeconds(1), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter(1, Duration.ZERO, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter(1, Duration.ofSeconds(1), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void propertiesWithNonsenseAreRefusedAtStartup() {
        assertThatThrownBy(() -> new RateLimitProperties(0, Duration.ofMinutes(1), 10, Duration.ofHours(1),
                120, Duration.ofMinutes(1), 30, Duration.ofMinutes(1), 1000, RateLimitProperties.Algorithm.TOKEN_BUCKET))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("login");
        assertThatThrownBy(() -> new RateLimitProperties(20, Duration.ofMinutes(1), 10, Duration.ofHours(1),
                120, Duration.ofMinutes(1), 30, Duration.ZERO, 1000, RateLimitProperties.Algorithm.TOKEN_BUCKET))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("movements");
        assertThatThrownBy(() -> new RateLimitProperties(20, Duration.ofMinutes(1), 10, Duration.ofHours(1),
                120, Duration.ofMinutes(1), 30, Duration.ofMinutes(1), 0, RateLimitProperties.Algorithm.TOKEN_BUCKET))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("max-tracked-keys");
    }
}
