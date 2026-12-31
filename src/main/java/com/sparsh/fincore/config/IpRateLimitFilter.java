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
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;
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
 * The address is ClientAddress.of(request): the TCP peer, never a header the caller can forge. IPv6 is counted by
 * its /64 network (the audit rows keep the full address).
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
            RateLimiter.Decision decision = limiterNamed(name).tryAcquire(countedAs(ClientAddress.of(request)));
            if (!decision.allowed()) {
                metrics.rateLimited(name);
                errors.rateLimited(request, response, decision);
                return;
            }
            RateLimitHeaders.apply(response, decision);
        }
        chain.doFilter(request, response);
    }

    /** One IPv6 machine is normally handed a whole /64, so the /64 is the client. IPv4 addresses count one by one. */
    private static String countedAs(String address) {
        if (address.indexOf(':') < 0) {
            return address;
        }
        try {
            InetAddress ip = InetAddress.getByName(address);   // a literal address, so no DNS lookup
            return ip instanceof Inet6Address
                    ? HexFormat.of().formatHex(ip.getAddress(), 0, 8) + "/64"
                    : ip.getHostAddress();                      // an IPv4 address written the IPv6 way
        } catch (UnknownHostException e) {
            return address;
        }
    }

    /** The limiter of the paths that need no token, else null. The name is also the metric's tag. */
    static String limiterNameFor(HttpServletRequest request) {   // package-visible for RateLimitPathsTest
        if (!"POST".equals(request.getMethod())) {
            return null;
        }
        return switch (RequestPaths.of(request)) {   // the decoded path, as routed (decision 0040)
            case "/api/v1/auth/login" -> "login";
            case "/api/v1/auth/register" -> "register";
            case "/api/v1/auth/refresh", "/api/v1/auth/logout" -> "session";
            default -> null;
        };
    }

    private RateLimiter limiterNamed(String name) {
        return switch (name) {
            case "login" -> limiters.loginPerIp();
            case "register" -> limiters.registerPerIp();
            default -> limiters.sessionPerIp();
        };
    }
}
