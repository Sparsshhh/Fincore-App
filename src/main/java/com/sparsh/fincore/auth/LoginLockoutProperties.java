package com.sparsh.fincore.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Decision 0032. After `maxAttempts` login attempts for the same email within `window`, further attempts are
 * refused for `lockDuration`, whether or not the password is right. A wrong value stops the application at startup.
 */
@ConfigurationProperties(prefix = "fincore.login-lockout")
public record LoginLockoutProperties(
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("15m") Duration window,
        @DefaultValue("15m") Duration lockDuration) {

    public LoginLockoutProperties {
        if (maxAttempts < 1 || window == null || window.isZero() || window.isNegative()
                || lockDuration == null || lockDuration.isZero() || lockDuration.isNegative()) {
            throw new IllegalArgumentException(
                    "fincore.login-lockout: max-attempts must be at least 1, window and lock-duration positive");
        }
    }
}
