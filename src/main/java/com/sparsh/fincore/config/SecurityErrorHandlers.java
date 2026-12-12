package com.sparsh.fincore.config;

import com.sparsh.fincore.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * Errors raised inside the security filter chain never reach GlobalExceptionHandler, so they are written through
 * the same JsonErrorWriter as every other filter, in the same JSON shape.
 */
@Component
public class SecurityErrorHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final JsonErrorWriter errors;

    SecurityErrorHandlers(JsonErrorWriter errors) {
        this.errors = errors;
    }

    /** 401: missing, expired or invalid token. */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        errors.write(request, response, ErrorCode.UNAUTHENTICATED);
    }

    /** 403: authenticated, but the wrong role. */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        errors.write(request, response, ErrorCode.FORBIDDEN);
    }
}
