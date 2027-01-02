package com.sparsh.fincore.common;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns every failure into the one JSON error shape. Two rules (decisions 0014 and 0029):
 * a mistake in the request is a 4xx and is never logged above DEBUG, with no stack trace and none of the
 * client's own text; anything unexpected is a 500 with a generic body, logged as an ERROR with its stack trace.
 * Only specific, understood exception types are mapped to a 4xx here, so a real server bug cannot hide as one.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Clock clock;

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiError> business(BusinessException e, HttpServletRequest req) {
        return respond(e.getCode(), e.getDetails(), req);
    }

    /** The client is told how long to wait, in the standard header as well as in words. */
    @ExceptionHandler(TooManyAttemptsException.class)
    ResponseEntity<ApiError> tooMany(TooManyAttemptsException e, HttpServletRequest req) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()));
        return respond(e.getCode(), e.getDetails(), req, headers);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalidBody(MethodArgumentNotValidException e, HttpServletRequest req) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .sorted(Comparator.naturalOrder())
                .toList();
        return respond(ErrorCode.VALIDATION_FAILED, details, req);
    }

    /**
     * The body is missing or is not the JSON this endpoint expects: a syntax error, a wrong type, a repeated
     * key or anything after the object (Jackson is configured to refuse the last two, see application.yml).
     * The parser's message is not returned or logged: it quotes the client's own text.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> unreadable(HttpMessageNotReadableException e, HttpServletRequest req) {
        // The size-limit filter cuts the stream with this exception, and Jackson wraps it.
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof RequestTooLargeException) {
                return respond(ErrorCode.PAYLOAD_TOO_LARGE, List.of(), req);
            }
        }
        return respond(ErrorCode.VALIDATION_FAILED, List.of("body: malformed or unreadable JSON"), req);
    }

    /** A query parameter such as ?page=abc. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> badParameter(MethodArgumentTypeMismatchException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, List.of(e.getName() + ": invalid value"), req);
    }

    /**
     * Spring Security's firewall refused part of the request, here a header or parameter that contains a
     * control character. For the URL it does this in the filter chain and answers 400 itself, but headers and
     * parameters are checked only when they are read, which happens inside the controller call, so the
     * exception arrives here. It can only be caused by what the client sent.
     */
    @ExceptionHandler(RequestRejectedException.class)
    ResponseEntity<ApiError> rejectedByFirewall(RequestRejectedException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, List.of("request: contains characters that are not allowed"), req);
    }

    /** Tomcat could not decode the query string (?page=%zz) or it has too many parameters. Tomcat 10 dropped those silently. */
    @ExceptionHandler(InvalidParameterException.class)
    ResponseEntity<ApiError> undecodableParameter(InvalidParameterException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, List.of("request: the query string cannot be read"), req);
    }

    /**
     * The database could not serve this request right now: a lock wait timeout or deadlock (the transaction
     * rolled back) or no free connection in the pool. Nothing was stored, so the client can safely retry.
     */
    @ExceptionHandler({TransientDataAccessException.class, CannotCreateTransactionException.class,
            DataAccessResourceFailureException.class})
    ResponseEntity<ApiError> temporarilyUnavailable(Exception e, HttpServletRequest req) {
        log.warn("Database unavailable for {}: {}", where(req), LogSafe.of(e.getMessage()));
        return respond(ErrorCode.TRY_AGAIN, List.of(), req);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiError> noResource(NoResourceFoundException e, HttpServletRequest req) {
        return respond(ErrorCode.NOT_FOUND, List.of(), req);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> wrongMethod(HttpRequestMethodNotSupportedException e, HttpServletRequest req) {
        return respond(ErrorCode.METHOD_NOT_ALLOWED, List.of(), req);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> wrongMediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest req) {
        return respond(ErrorCode.UNSUPPORTED_MEDIA_TYPE, List.of(), req);
    }

    /**
     * Other Spring MVC client errors (missing parameter, unacceptable Accept header, bad binding, ...).
     * They carry their own status; without this they would fall into the catch-all and become a 500.
     */
    @ExceptionHandler({ServletException.class, ErrorResponseException.class})
    ResponseEntity<ApiError> springError(Exception e, HttpServletRequest req) {
        if (e instanceof ErrorResponse er) {
            ErrorCode code = ErrorCode.forStatus(er.getStatusCode().value());
            if (code == ErrorCode.INTERNAL_ERROR) {
                log.error("Server error on {}", where(req), e);
            }
            return respond(code, List.of(), req);
        }
        return unexpected(e, req);
    }

    /** Anything unexpected: log everything on the server, return nothing internal to the client. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception e, HttpServletRequest req) {
        log.error("Unhandled error on {}", where(req), e);
        return respond(ErrorCode.INTERNAL_ERROR, List.of(), req);
    }

    /** Method and path for a log line. Both come from the client, so both are cleaned. */
    private static String where(HttpServletRequest req) {
        return LogSafe.of(req.getMethod()) + " " + LogSafe.of(req.getRequestURI());
    }

    private ResponseEntity<ApiError> respond(ErrorCode code, List<String> details, HttpServletRequest req) {
        return respond(code, details, req, new HttpHeaders());
    }

    /** The answer itself (including the explicit JSON content type) is built by ApiError.response. */
    private ResponseEntity<ApiError> respond(ErrorCode code, List<String> details, HttpServletRequest req,
                                             HttpHeaders headers) {
        // One short line, off by default, and only our own code names plus the cleaned path: a client can
        // send bad requests as fast as it likes, so they must not be able to fill or forge the log.
        if (code.status().is4xxClientError() && log.isDebugEnabled()) {
            log.debug("Rejected {} with {}", where(req), code);
        }
        return ApiError.response(code, details, clock.instant(), req.getRequestURI(), headers);
    }
}
