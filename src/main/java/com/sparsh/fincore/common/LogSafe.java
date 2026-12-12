package com.sparsh.fincore.common;

/**
 * Text that came from a request, made safe to write on one log line. A line break in a path or a message
 * would let a client forge a second, genuine-looking log line, so every control character and Unicode line
 * separator becomes "_", and the text is cut to a fixed length so one request cannot write kilobytes.
 */
final class LogSafe {

    static final int MAX_LENGTH = 200;

    private static final char LINE_SEPARATOR = 0x2028;
    private static final char PARAGRAPH_SEPARATOR = 0x2029;

    private LogSafe() {
    }

    static String of(String text) {
        if (text == null) {
            return "";
        }
        int length = Math.min(text.length(), MAX_LENGTH);
        StringBuilder safe = new StringBuilder(length + 3);
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            safe.append(Character.isISOControl(c) || c == LINE_SEPARATOR || c == PARAGRAPH_SEPARATOR ? '_' : c);
        }
        return text.length() > MAX_LENGTH ? safe.append("...").toString() : safe.toString();
    }
}
