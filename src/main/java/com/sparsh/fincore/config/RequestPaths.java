package com.sparsh.fincore.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

/**
 * Decision 0040. The path every check in this package compares: decoded, without the context path and without
 * ";..." parameters, which is the path Spring MVC routes on. Comparing the raw request URI instead let a client
 * percent-encode one letter ("/api/v1/%74ransfers"): the controller still ran, but the rate limits matched nothing.
 * Every path check uses this, so a check and the routing can never disagree about which endpoint a request is for.
 */
final class RequestPaths {

    private RequestPaths() {
    }

    static String of(HttpServletRequest request) {
        // The shared default instance decodes and strips ";" content; it is safe to use from many threads.
        return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
    }
}
