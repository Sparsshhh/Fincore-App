package com.sparsh.fincore.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Decision 0032. Every limit is "limit requests per window". A wrong value stops the application at startup
 * rather than silently disabling protection.
 */
@ConfigurationProperties(prefix = "fincore.rate-limit")
public record RateLimitProperties(
        /** POST /auth/login, counted per client IP address. Also protects the password hashing, which is slow. */
        @DefaultValue("20") int loginPerIp,
        @DefaultValue("1m") Duration loginWindow,
        /** POST /auth/register, per client IP address. Each registration creates rows and runs a slow hash. */
        @DefaultValue("10") int registerPerIp,
        @DefaultValue("1h") Duration registerWindow,
        /** Every authenticated request, per user. Also refresh and logout, counted apart, per client IP address. */
        @DefaultValue("120") int perUser,
        @DefaultValue("1m") Duration perUserWindow,
        /** Money movements (transfer, withdraw, deposit), per user, on top of the general per-user limit. */
        @DefaultValue("30") int movementsPerUser,
        @DefaultValue("1m") Duration movementsWindow,
        /** The most clients (keys) each limiter remembers at once; see FixedWindowLimiter. */
        @DefaultValue("100000") int maxTrackedKeys,
        /** How requests are counted. TOKEN_BUCKET allows a burst and a steady average; FIXED_WINDOW is simpler. */
        @DefaultValue("token-bucket") Algorithm algorithm) {

    public enum Algorithm { TOKEN_BUCKET, FIXED_WINDOW }

    public RateLimitProperties {
        require(loginPerIp, loginWindow, "login");
        require(registerPerIp, registerWindow, "register");
        require(perUser, perUserWindow, "per-user");
        require(movementsPerUser, movementsWindow, "movements");
        if (maxTrackedKeys < 1) {
            throw new IllegalArgumentException("fincore.rate-limit.max-tracked-keys must be at least 1");
        }
        if (algorithm == null) {
            throw new IllegalArgumentException("fincore.rate-limit.algorithm must be token-bucket or fixed-window");
        }
    }

    private static void require(int limit, Duration window, String name) {
        if (limit < 1 || window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException(
                    "fincore.rate-limit: the " + name + " limit must be at least 1 and its window positive");
        }
    }
}
