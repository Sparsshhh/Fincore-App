package com.sparsh.fincore.config;

import com.sparsh.fincore.common.ClientAddress;
import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.ratelimit.RateLimiter;
import com.sparsh.fincore.ratelimit.RateLimiters;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Decision 0032. Login and registration need no token, so the only thing to count them against is the caller's
 * address. Runs right after the size and content-type guards and ahead of the security chain, so a request over
 * the limit is refused before its body is parsed and before any password is hashed (a BCrypt hash is by far the
 * most expensive thing a public request can make this service do).
 * <p>
 * The address is ClientAddress.of(request): the TCP peer, never a header the caller can forge.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
public class IpRateLimitFilter extends OncePerRequestFilter {

    private final RateLimiters limiters;
    private final JsonErrorWriter errors;
    private final FincoreMetrics metrics;

    public IpRateLimitFilter(RateLimiters limiters, JsonErrorWriter errors, FincoreMetrics metrics) {
        this.limiters = limiters;
        this.errors = errors;
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String name = limiterNameFor(request);
        if (name != null) {
            RateLimiter.Decision decision = limiterNamed(name).tryAcquire(ClientAddress.of(request));
            if (!decision.allowed()) {
                metrics.rateLimited(name);
                errors.rateLimited(request, response, decision);
                return;
            }
            RateLimitHeaders.apply(response, decision);
        }
        chain.doFilter(request, response);
    }

    /** "login" or "register" for the two limited paths, else null. The name is also the metric's tag. */
    static String limiterNameFor(HttpServletRequest request) {   // package-visible for RateLimitPathsTest
        if (!"POST".equals(request.getMethod())) {
            return null;
        }
        return switch (RequestPaths.of(request)) {   // the decoded path, as routed (decision 0040)
            case "/api/v1/auth/login" -> "login";
            case "/api/v1/auth/register" -> "register";
            default -> null;
        };
    }

    private RateLimiter limiterNamed(String name) {
        return name.equals("login") ? limiters.loginPerIp() : limiters.registerPerIp();
    }
}
