package com.sparsh.fincore.config;

import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.ratelimit.RateLimiter;
import com.sparsh.fincore.ratelimit.RateLimiters;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Decision 0032. Counts each authenticated request against the user who made it: one general limit for every
 * call, and a stricter one for money movements. A stolen token or a buggy client can therefore not hammer the
 * database, and a script cannot spray transfers faster than a person plausibly would.
 * <p>
 * Runs inside the security chain, right after the bearer token has been checked, because the user is only known
 * from there on. A request with no valid token passes straight through (the chain answers 401), so someone
 * without a token cannot use up another user's allowance. It is created by SecurityConfig and is deliberately NOT a
 * Spring bean, because a bean of type Filter would also be registered a second time as an ordinary servlet filter.
 */
final class UserRateLimitFilter extends OncePerRequestFilter {

    /** Money movements. A new movement endpoint that is missing here is still covered by the general limit. */
    private static final Set<String> MOVEMENT_PATHS =
            Set.of("/api/v1/transfers", "/api/v1/wallet/withdraw", "/api/v1/wallet/deposit");

    private final RateLimiters limiters;
    private final JsonErrorWriter errors;
    private final FincoreMetrics metrics;

    UserRateLimitFilter(RateLimiters limiters, JsonErrorWriter errors, FincoreMetrics metrics) {
        this.limiters = limiters;
        this.errors = errors;
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof AbstractOAuth2TokenAuthenticationToken<?> && auth.isAuthenticated()) {
            String user = auth.getName();   // the token's subject: the user id
            RateLimiter.Decision decision = limiters.perUser().tryAcquire(user);
            String refusedBy = "user";
            if (decision.allowed() && isMovement(request)) {
                // Both limits apply to a movement; tell the client about the one it is closer to.
                RateLimiter.Decision movement = limiters.movementsPerUser().tryAcquire(user);
                refusedBy = "movements";
                decision = RateLimiter.Decision.tighter(decision, movement);
            }
            if (!decision.allowed()) {
                metrics.rateLimited(refusedBy);
                errors.rateLimited(request, response, decision);
                return;
            }
            RateLimitHeaders.apply(response, decision);
        }
        chain.doFilter(request, response);
    }

    static boolean isMovement(HttpServletRequest request) {   // package-visible for RateLimitPathsTest
        return "POST".equals(request.getMethod()) && MOVEMENT_PATHS.contains(RequestPaths.of(request));   // decoded (0040)
    }
}
