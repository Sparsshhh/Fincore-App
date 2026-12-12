package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.Money;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * The direction is from the caller's side. counterpartyEmail is the other user for a transfer
 * and null for a deposit or withdrawal, so the system account's address is never shown.
 * Never contains a password hash, a request hash, or another user's idempotency key.
 * <p>
 * A replay must return the same body as the first response. The first response is built from the
 * request's amount and the second from the stored row, so the amount is normalised to 2 decimals here.
 * Timestamps already agree, because the Clock bean ticks at microsecond precision like DATETIME(6).
 */
public record TransactionResponse(Long id, TransactionType type, TransactionStatus status, BigDecimal amount,
                                  String currency, Direction direction, String counterpartyEmail,
                                  String failureReason, String remarks, Instant createdAt, Instant completedAt) {

    public enum Direction { SENT, RECEIVED }

    public static TransactionResponse from(Transaction t, long callerWalletId, String counterpartyEmail) {
        Direction direction = t.getSenderWalletId() == callerWalletId ? Direction.SENT : Direction.RECEIVED;
        BigDecimal amount = Money.display(t.getAmount());
        return new TransactionResponse(t.getId(), t.getType(), t.getStatus(), amount, t.getCurrency(),
                direction, counterpartyEmail, t.getFailureReason(), t.getRemarks(), t.getCreatedAt(), t.getCompletedAt());
    }
}
