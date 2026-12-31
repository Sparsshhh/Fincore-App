package com.sparsh.fincore.ratelimit;

import java.time.Clock;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * The five limiters, built once from the configuration and shared by the filters that use them. The filters see
 * only the RateLimiter interface; the algorithm is chosen here, from `fincore.rate-limit.algorithm` (decision 0033).
 */
@Component
public class RateLimiters {

    private final RateLimiter loginPerIp;
    private final RateLimiter registerPerIp;
    private final RateLimiter sessionPerIp;
    private final RateLimiter perUser;
    private final RateLimiter movementsPerUser;

    public RateLimiters(RateLimitProperties p, Clock clock) {
        this.loginPerIp = create(p, p.loginPerIp(), p.loginWindow(), clock);
        this.registerPerIp = create(p, p.registerPerIp(), p.registerWindow(), clock);
        // Refresh and logout cost one short lookup, like any signed-in request, so they get the same allowance.
        this.sessionPerIp = create(p, p.perUser(), p.perUserWindow(), clock);
        this.perUser = create(p, p.perUser(), p.perUserWindow(), clock);
        this.movementsPerUser = create(p, p.movementsPerUser(), p.movementsWindow(), clock);
    }

    /** The one place that knows which algorithms exist. A shared-store algorithm would be one more case. */
    private static RateLimiter create(RateLimitProperties p, int limit, Duration window, Clock clock) {
        return switch (p.algorithm()) {
            case TOKEN_BUCKET -> new TokenBucketLimiter(limit, window, p.maxTrackedKeys(), clock);
            case FIXED_WINDOW -> new FixedWindowLimiter(limit, window, p.maxTrackedKeys(), clock);
        };
    }

    public RateLimiter loginPerIp() {
        return loginPerIp;
    }

    public RateLimiter registerPerIp() {
        return registerPerIp;
    }

    public RateLimiter sessionPerIp() {
        return sessionPerIp;
    }

    public RateLimiter perUser() {
        return perUser;
    }

    public RateLimiter movementsPerUser() {
        return movementsPerUser;
    }
}
