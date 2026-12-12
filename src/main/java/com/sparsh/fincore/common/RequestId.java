package com.sparsh.fincore.common;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * The id that ties one request to every log line it wrote and to the error it was answered with (decision 0033).
 * A client or gateway may send its own in X-Request-Id, so a request can be followed across systems; otherwise one is
 * made up. A value from outside is only accepted if it is short and plain, because it ends up in log lines and in a
 * response header: anything else (spaces, line breaks, markup) is replaced, never cleaned, so it cannot forge a log line.
 */
public final class RequestId {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    /** Where the filter keeps the id for the rest of the request, including a forward to /error. */
    public static final String ATTRIBUTE = RequestId.class.getName() + ".id";

    private static final Pattern ACCEPTABLE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private RequestId() {
    }

    /** The id of the request running on this thread, or null outside a request. */
    public static String current() {
        return MDC.get(MDC_KEY);
    }

    /** The client's id if it is plain and short, else a new random one. */
    public static String resolve(String incoming) {
        return incoming != null && ACCEPTABLE.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
    }
}
