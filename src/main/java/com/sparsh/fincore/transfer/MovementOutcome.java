package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.ErrorCode;

/**
 * Two shapes. A business rejection is returned, never thrown: a thrown runtime exception
 * would roll back the FAILED transaction row.
 */
public sealed interface MovementOutcome {

    record Completed(Transaction transaction) implements MovementOutcome {
    }

    record Rejected(Transaction transaction, ErrorCode reason) implements MovementOutcome {
    }
}
