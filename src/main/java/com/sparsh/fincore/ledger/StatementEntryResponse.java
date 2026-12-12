package com.sparsh.fincore.ledger;

import com.sparsh.fincore.common.Money;
import java.math.BigDecimal;
import java.time.Instant;

public record StatementEntryResponse(Long entryId, Long transactionId, EntryDirection direction,
                                     BigDecimal amount, BigDecimal balanceAfter, String remarks, Instant createdAt) {

    /** remarks is the note on the transaction this entry belongs to, or null. */
    public static StatementEntryResponse from(LedgerEntry e, String remarks) {
        return new StatementEntryResponse(e.getId(), e.getTransactionId(), e.getDirection(),
                Money.display(e.getAmount()), Money.display(e.getBalanceAfter()), remarks, e.getCreatedAt());
    }
}
