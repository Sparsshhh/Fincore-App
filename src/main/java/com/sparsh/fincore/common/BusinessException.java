package com.sparsh.fincore.common;

import java.util.List;

/** Every expected, client-facing failure. The handler needs one method for all of them. */
public class BusinessException extends RuntimeException {

    private final ErrorCode code;
    private final List<String> details;

    public BusinessException(ErrorCode code) {
        this(code, List.of());
    }

    /** With one detail line for the client, such as "page: too large". Fixed text only, never request content. */
    public BusinessException(ErrorCode code, String detail) {
        this(code, List.of(detail));
    }

    private BusinessException(ErrorCode code, List<String> details) {
        super(code.defaultMessage());
        this.code = code;
        this.details = details;
    }

    public ErrorCode getCode() {
        return code;
    }

    public List<String> getDetails() {
        return details;
    }
}
