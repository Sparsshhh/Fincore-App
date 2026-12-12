package com.sparsh.fincore.common;

import java.io.IOException;

/** Thrown while reading a request body that went past the size limit. */
public class RequestTooLargeException extends IOException {

    public RequestTooLargeException(long limitBytes) {
        super("Request body exceeds " + limitBytes + " bytes");
    }
}
