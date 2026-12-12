package com.sparsh.fincore.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TransactionTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static Transaction pending() {
        MovementCommand command = new MovementCommand(TransactionType.TRANSFER, 1L, 2L, 3L,
                new BigDecimal("10.00"), "INR", "key-1", "a".repeat(64), null);
        return Transaction.pending(command, NOW);
    }

    @Test
    void startsPending() {
        Transaction t = pending();
        assertThat(t.getStatus()).isEqualTo(TransactionStatus.PENDING);
        assertThat(t.getCompletedAt()).isNull();
        assertThat(t.getFailureReason()).isNull();
    }

    @Test
    void complete_setsStatusAndTime() {
        Transaction t = pending();
        t.complete(NOW.plusSeconds(1));

        assertThat(t.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(t.getCompletedAt()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void fail_setsStatusAndReason() {
        Transaction t = pending();
        t.fail("INSUFFICIENT_BALANCE");

        assertThat(t.getStatus()).isEqualTo(TransactionStatus.FAILED);
        assertThat(t.getFailureReason()).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(t.getCompletedAt()).isNull();
    }

    @Test
    void completeAndFail_refuseToRunUnlessPending() {
        Transaction completed = pending();
        completed.complete(NOW);
        assertThatThrownBy(() -> completed.complete(NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> completed.fail("X")).isInstanceOf(IllegalStateException.class);

        Transaction failed = pending();
        failed.fail("X");
        assertThatThrownBy(() -> failed.complete(NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> failed.fail("Y")).isInstanceOf(IllegalStateException.class);
    }
}
