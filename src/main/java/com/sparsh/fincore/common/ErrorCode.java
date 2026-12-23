package com.sparsh.fincore.common;

import org.springframework.http.HttpStatus;

/** Stable error codes returned to clients, each with its HTTP status and a safe default message. */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "The request is not valid."),
    IDEMPOTENCY_KEY_INVALID(HttpStatus.BAD_REQUEST, "The Idempotency-Key header is missing or malformed."),
    SELF_TRANSFER(HttpStatus.BAD_REQUEST, "You cannot transfer money to yourself."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Authentication is required."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid email or password."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "You do not have permission to do this."),
    RECEIVER_NOT_FOUND(HttpStatus.NOT_FOUND, "The receiver could not be found."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "The resource was not found."),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "The request body is too large."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "The requested response format is not supported."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This method is not supported for this path."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The content type is not supported."),
    EMAIL_TAKEN(HttpStatus.CONFLICT, "This email is already registered."),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "This Idempotency-Key was already used for a different request."),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Please slow down and try again later."),
    TOO_MANY_LOGIN_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS,
            "Too many login attempts. Please wait before trying again."),
    INSUFFICIENT_BALANCE(HttpStatus.UNPROCESSABLE_ENTITY, "The wallet balance is lower than the requested amount."),
    BALANCE_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "The resulting balance would exceed the maximum allowed."),
    RECEIVER_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "The receiver's wallet cannot accept this amount."),
    MONTHLY_TOPUP_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "This would pass the monthly top-up limit."),
    CURRENCY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "The wallet currencies do not match."),
    TRY_AGAIN(HttpStatus.SERVICE_UNAVAILABLE, "The service is busy. Please retry."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    /**
     * The code for an error that arrives only as an HTTP status: a Spring MVC exception that carries its own
     * status, or an error the server forwarded to /error. An unknown 4xx is still the client's mistake, and
     * anything else is a server error.
     */
    public static ErrorCode forStatus(int status) {
        return switch (status) {
            case 400 -> VALIDATION_FAILED;
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 429 -> TOO_MANY_REQUESTS;
            case 503 -> TRY_AGAIN;
            default -> status >= 400 && status < 500 ? VALIDATION_FAILED : INTERNAL_ERROR;
        };
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
