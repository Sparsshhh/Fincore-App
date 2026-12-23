package com.sparsh.fincore.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class TopUpMonthTest {

    /** 18:30 UTC on the last day of a month is already the 1st in India. */
    @Test
    void theTopUpMonthTurnsAtMidnightInIndia_notInUtc() {
        assertThat(MovementExecutor.monthStart(Instant.parse("2026-12-31T18:29:59Z")))
                .isEqualTo(Instant.parse("2026-11-30T18:30:00Z"));
        assertThat(MovementExecutor.monthStart(Instant.parse("2026-12-31T18:30:00Z")))
                .isEqualTo(Instant.parse("2026-12-31T18:30:00Z"));
    }
}
