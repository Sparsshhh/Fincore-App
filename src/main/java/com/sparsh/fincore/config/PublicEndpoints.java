package com.sparsh.fincore.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * The only requests that need no token: login, register, refresh and logout (they work from
 * the cookie of decision 0058), the health endpoint, the API documentation and the web
 * app's own files (decision 0036).
 * Exact method and path.
 * One matcher is used for BOTH the authorization rule and the bearer-token resolver, so the two can never drift
 * apart. A future route such as /api/v1/auth/me is deliberately NOT public: it would need a token to know who
 * is asking, and a broad "/auth/**" rule would have silently ignored that token.
 */
final class PublicEndpoints implements RequestMatcher {

    static final PublicEndpoints INSTANCE = new PublicEndpoints();

    private PublicEndpoints() {
    }

    @Override
    public boolean matches(HttpServletRequest request) {
        String method = request.getMethod();
        String path = RequestPaths.of(request);   // the decoded path Spring routes on (decision 0040)
        if ("POST".equals(method)) {
            return path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/register")
                    || path.equals("/api/v1/auth/refresh") || path.equals("/api/v1/auth/logout");
        }
        if ("GET".equals(method)) {
            return isWebAppPage(path) || path.equals("/favicon.svg") || path.startsWith("/assets/")
                    || path.equals("/actuator/health") || path.startsWith("/actuator/health/")
                    // API documentation and Swagger UI, for trying the API in a browser.
                    || path.equals("/v3/api-docs") || path.startsWith("/v3/api-docs/")
                    || path.equals("/swagger-ui.html") || path.startsWith("/swagger-ui/");
        }
        return false;
    }

    /**
     * Decision 0036: the web app's page. It and its files (/assets/..., /favicon.svg) are public, because the page is
     * what lets a person sign in; everything it shows comes from the API, which still needs the token. GET only.
     */
    static boolean isWebAppPage(String path) {
        return path.equals("/") || path.equals("/index.html");
    }
}
