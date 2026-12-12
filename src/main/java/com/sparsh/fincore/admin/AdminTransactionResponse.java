package com.sparsh.fincore.admin;

import com.sparsh.fincore.common.Money;
import com.sparsh.fincore.transfer.Transaction;
import com.sparsh.fincore.transfer.TransactionStatus;
import com.sparsh.fincore.transfer.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;

/** An admin sees every transaction, but still never an idempotency key or a request hash. */
public record AdminTransactionResponse(Long id, TransactionType type, TransactionStatus status,
                                       Long senderWalletId, Long receiverWalletId, BigDecimal amount, String currency,
                                       Long initiatedBy, String failureReason, Instant createdAt, Instant completedAt) {

    public static AdminTransactionResponse from(Transaction t) {
        return new AdminTransactionResponse(t.getId(), t.getType(), t.getStatus(), t.getSenderWalletId(),
                t.getReceiverWalletId(), Money.display(t.getAmount()), t.getCurrency(),
                t.getInitiatedBy(), t.getFailureReason(), t.getCreatedAt(), t.getCompletedAt());
    }
}
