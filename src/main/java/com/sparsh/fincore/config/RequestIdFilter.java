package com.sparsh.fincore.config;

import com.sparsh.fincore.common.RequestId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an id before anything else runs (decision 0033): it goes into the logging context, so every log
 * line of the request carries it, into the X-Request-Id response header, and into the "requestId" field of an error
 * body, so a client who reports a problem can quote one string and an operator can find every line it wrote.
 * <p>
 * First in the chain, ahead even of the size limit, so a refused request has one too. It also runs again when the
 * container forwards an error to /error (after the first pass has cleaned up), and reuses the same id then. The logging
 * context belongs to the thread, which the pool reuses, so it is always removed in a finally block.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = (String) request.getAttribute(RequestId.ATTRIBUTE);
        if (id == null) {
            id = RequestId.resolve(request.getHeader(RequestId.HEADER));
            request.setAttribute(RequestId.ATTRIBUTE, id);
        }
        response.setHeader(RequestId.HEADER, id);
        MDC.put(RequestId.MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(RequestId.MDC_KEY);
        }
    }
}
