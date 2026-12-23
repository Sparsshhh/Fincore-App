package com.sparsh.fincore.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * How an amount leaves the API: always two decimal places. One definition, so a new response class cannot show
 * "50" in one place and "50.00" in another, and so a replay (built from the stored row) is byte-identical to the
 * first response (built from the request).
 */
public final class Money {

    private Money() {
    }

    /**
     * Two decimal places. It never rounds: every amount is validated to at most 2 decimals on the way in, and the
     * 4-place database columns therefore never hold more. If one ever did, this throws instead of silently
     * changing a figure.
     */
    public static BigDecimal display(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    /** "1,00,000.00": Indian grouping, for a non-negative amount written into a message. */
    public static String grouped(BigDecimal amount) {
        StringBuilder text = new StringBuilder(amount.setScale(2, RoundingMode.DOWN).toPlainString());
        for (int at = text.length() - 6; at > 0; at -= 2) {   // before the last three rupee digits, then every two
            text.insert(at, ',');
        }
        return text.toString();
    }
}
