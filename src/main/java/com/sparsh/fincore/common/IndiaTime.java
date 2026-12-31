package com.sparsh.fincore.common;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

/** A "day" and a "calendar month" are those where the rupees are, whatever zone the server or the browser is in. */
public final class IndiaTime {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private IndiaTime() {
    }

    public static LocalDate dateOf(Instant instant) {
        return instant.atZone(INDIA).toLocalDate();
    }

    /** Midnight in India on the first day of this month. */
    public static Instant startOf(YearMonth month) {
        return month.atDay(1).atStartOfDay(INDIA).toInstant();
    }

    /** Midnight in India on the first day of the month that `now` falls in. */
    public static Instant monthStart(Instant now) {
        return startOf(YearMonth.from(dateOf(now)));
    }
}
