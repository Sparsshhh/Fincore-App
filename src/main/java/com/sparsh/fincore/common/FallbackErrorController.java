package com.sparsh.fincore.common;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves /error, the page the server forwards to when an error is raised outside a controller. It replaces
 * Spring Boot's default error controller for two reasons (decision 0029): that one answered 500 to any
 * logged-in client that simply requested /error, because such a request carries no error status, and it
 * answers in a different JSON shape. A client asking for /error directly needs a token like any other request; the
 * server's own forward after a failure is always let through (decision 0037), so the client gets the real status.
 */
@RestController
@Hidden   // not part of the API, so not in the OpenAPI document
public class FallbackErrorController implements ErrorController {

    private final Clock clock;

    public FallbackErrorController(Clock clock) {
        this.clock = clock;
    }

    @RequestMapping("${server.error.path:${error.path:/error}}")
    ResponseEntity<ApiError> error(HttpServletRequest req) {
        // The server sets these two attributes when it forwards a real error. Without them a client asked for
        // /error directly, and there is nothing here to find.
        Object status = req.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        Object failedPath = req.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        ErrorCode code = status instanceof Integer s ? ErrorCode.forStatus(s) : ErrorCode.NOT_FOUND;
        String path = failedPath instanceof String p ? p : req.getRequestURI();
        return ApiError.response(code, List.of(), clock.instant(), path);
    }
}
