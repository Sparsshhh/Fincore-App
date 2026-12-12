package com.sparsh.fincore.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparsh.fincore.common.ApiError;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * Writes the standard JSON error from a servlet filter or a security handler, which run before Spring MVC and so
 * cannot use the exception handler. One place, so every one of them answers in exactly the same shape as the rest
 * of the API.
 */
@Component
class JsonErrorWriter {

    private final ObjectMapper mapper;
    private final Clock clock;

    JsonErrorWriter(ObjectMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code) throws IOException {
        write(request, response, code, List.of());
    }

    void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code, List<String> details)
            throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiError.of(code, details, clock.instant(), request.getRequestURI()));
    }

    /** 429 with Retry-After (whole seconds, at least 1), for a request a rate limiter refused. */
    void rateLimited(HttpServletRequest request, HttpServletResponse response, RateLimiter.Decision decision)
            throws IOException {
        RateLimitHeaders.apply(response, decision);
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, decision.retryAfterSeconds())));
        write(request, response, ErrorCode.TOO_MANY_REQUESTS);
    }
}
