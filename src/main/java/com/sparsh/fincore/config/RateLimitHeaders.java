package com.sparsh.fincore.config;

import com.sparsh.fincore.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tells the client where it stands, on every answer from a limited path, so a well-behaved client can slow down
 * before it hits the wall. Header names follow the IETF "RateLimit header fields" draft; the values are plain numbers:
 * the burst size, the requests still allowed, and the seconds until the full allowance is back.
 */
final class RateLimitHeaders {

    private RateLimitHeaders() {
    }

    static void apply(HttpServletResponse response, RateLimiter.Decision decision) {
        response.setHeader("RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("RateLimit-Remaining", String.valueOf(decision.remaining()));
        response.setHeader("RateLimit-Reset", String.valueOf(decision.resetSeconds()));
    }
}
