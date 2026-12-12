package com.sparsh.fincore.common;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The "bookmark" a list gives the client to continue after the last row it returned (keyset pagination, decision 0033).
 * It is the position of that row (an id, or a timestamp and an id) written as numbers joined by ":" and encoded as
 * URL-safe base64, so it travels in a query string and the client treats it as an opaque string.
 * <p>
 * It is not signed, on purpose: every list query is already limited to what the caller may see, so a made-up cursor
 * can only point somewhere inside the caller's own data. What matters is that a malformed one is a clean 400 and never
 * reaches the database as something it cannot compare (decision 0029).
 */
public final class Cursor {

    private static final int MAX_LENGTH = 64;
    private static final Pattern NUMBERS = Pattern.compile("\\d{1,18}(:\\d{1,18})*");

    private Cursor() {
    }

    public static String encode(long... parts) {
        String joined = Arrays.stream(parts).mapToObj(Long::toString).collect(Collectors.joining(":"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(joined.getBytes(StandardCharsets.US_ASCII));
    }

    /** True when the client sent no cursor, so the list starts at its newest row. A blank value counts as none. */
    public static boolean isAbsent(String cursor) {
        return cursor == null || cursor.isBlank();
    }

    /** The numbers inside a cursor, or a 400 "cursor: invalid" for anything that is not exactly what encode wrote. */
    public static long[] decode(String cursor, int expectedParts) {
        try {
            if (cursor.length() > MAX_LENGTH) {
                throw invalid();
            }
            String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII);
            if (!NUMBERS.matcher(text).matches()) {
                throw invalid();
            }
            long[] parts = Arrays.stream(text.split(":")).mapToLong(Long::parseLong).toArray();
            if (parts.length != expectedParts || !encode(parts).equals(cursor)) {   // also refuses padding, "007", etc.
                throw invalid();
            }
            return parts;
        } catch (IllegalArgumentException e) {   // bad base64 or a number that does not parse
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, "cursor: invalid");
    }
}
