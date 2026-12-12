package com.sparsh.fincore.common;

/** A business failure that also tells the client when to come back (the Retry-After header). */
public class TooManyAttemptsException extends BusinessException {

    private final long retryAfterSeconds;

    public TooManyAttemptsException(ErrorCode code, long retryAfterSeconds) {
        super(code);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
