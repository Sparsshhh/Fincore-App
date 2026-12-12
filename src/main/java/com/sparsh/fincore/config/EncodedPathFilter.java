package com.sparsh.fincore.config;

import com.sparsh.fincore.common.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Decision 0040. Refuses any request whose path contains a percent-encoded character, with the ordinary JSON 400.
 * <p>
 * The rate limits once compared the raw path, so "/api/v1/%74ransfers" reached the transfer controller (Spring decodes
 * before routing) while matching no limit. The checks now use the decoded path (RequestPaths), and this filter is the
 * second layer: no FinCore path needs encoding (ids are numbers, paging and filters are query parameters, file names
 * are plain), so an encoded path is either a mistake or an attempt to make two parts of the server disagree about
 * which endpoint was asked for. Only the path is checked; the query string may be encoded as usual.
 * <p>
 * Runs right after RequestIdFilter, so the refusal carries a request id, and before everything else.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class EncodedPathFilter extends OncePerRequestFilter {

    private final JsonErrorWriter errors;

    public EncodedPathFilter(JsonErrorWriter errors) {
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getRequestURI().indexOf('%') >= 0) {
            errors.write(request, response, ErrorCode.VALIDATION_FAILED,
                    List.of("path: percent-encoded characters are not allowed"));
            return;
        }
        chain.doFilter(request, response);
    }
}
