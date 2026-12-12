package com.sparsh.fincore.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fincore.jwt")
public record JwtProperties(String secret, Duration ttl) {

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException(
                    "fincore.jwt.secret must be at least 32 bytes. Set the FINCORE_JWT_SECRET environment variable.");
        }
        if (ttl == null) {
            ttl = Duration.ofMinutes(15);
        }
    }
}
