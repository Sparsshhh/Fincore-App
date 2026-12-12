package com.sparsh.fincore.transfer;

import java.math.BigDecimal;

/** Transfer, deposit and withdraw all become one of these and run through the same two methods. */
public record MovementCommand(
        TransactionType type,
        long userId,
        long senderWalletId,
        long receiverWalletId,
        BigDecimal amount,
        String currency,
        String idempotencyKey,
        String requestHash,
        String remarks) {
}
