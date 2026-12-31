package com.sparsh.fincore.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimitersTest {

    private static RateLimitProperties with(RateLimitProperties.Algorithm algorithm) {
        return new RateLimitProperties(20, Duration.ofMinutes(1), 10, Duration.ofHours(1),
                120, Duration.ofMinutes(1), 30, Duration.ofMinutes(1), 1000, algorithm);
    }

    @Test
    void theConfiguredAlgorithmIsUsedForEveryLimiter() {
        RateLimiters bucket = new RateLimiters(with(RateLimitProperties.Algorithm.TOKEN_BUCKET), Clock.systemUTC());
        RateLimiters window = new RateLimiters(with(RateLimitProperties.Algorithm.FIXED_WINDOW), Clock.systemUTC());

        for (RateLimiter l : new RateLimiter[] {bucket.loginPerIp(), bucket.registerPerIp(), bucket.sessionPerIp(), bucket.perUser(),
                bucket.movementsPerUser()}) {
            assertThat(l).isInstanceOf(TokenBucketLimiter.class);
        }
        for (RateLimiter l : new RateLimiter[] {window.loginPerIp(), window.registerPerIp(), window.sessionPerIp(), window.perUser(),
                window.movementsPerUser()}) {
            assertThat(l).isInstanceOf(FixedWindowLimiter.class);
        }
    }

    @Test
    void eachLimiterGetsItsOwnLimit() {
        RateLimiters limiters = new RateLimiters(with(RateLimitProperties.Algorithm.TOKEN_BUCKET), Clock.systemUTC());

        assertThat(limiters.loginPerIp().tryAcquire("x").limit()).isEqualTo(20);
        assertThat(limiters.registerPerIp().tryAcquire("x").limit()).isEqualTo(10);
        assertThat(limiters.perUser().tryAcquire("x").limit()).isEqualTo(120);
        assertThat(limiters.movementsPerUser().tryAcquire("x").limit()).isEqualTo(30);
    }
}
