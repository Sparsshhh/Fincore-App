package com.sparsh.fincore.common;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The one JSON shape every error uses. */
public record ApiError(String code, String message, List<String> details, Instant timestamp, String path,
                       String requestId) {

    public static ApiError of(ErrorCode code, List<String> details, Instant now, String path) {
        // The id of the request being answered (see RequestIdFilter), so a reported error can be found in the log.
        return new ApiError(code.name(), code.defaultMessage(), details, now, path, RequestId.current());
    }

    /**
     * The complete HTTP answer for an error raised inside Spring MVC: the code's status, an explicit JSON content
     * type (without it a client sending "Accept: text/html" would make Spring fail to write the body) and this shape.
     * The one place that is built, so the exception handler and the /error controller cannot answer differently.
     */
    public static ResponseEntity<ApiError> response(ErrorCode code, List<String> details, Instant now, String path) {
        return response(code, details, now, path, new HttpHeaders());
    }

    /** The same, with extra headers such as Retry-After. */
    public static ResponseEntity<ApiError> response(ErrorCode code, List<String> details, Instant now, String path,
                                                    HttpHeaders headers) {
        return ResponseEntity.status(code.status()).headers(headers).contentType(MediaType.APPLICATION_JSON)
                .body(of(code, details, now, path));
    }
}
