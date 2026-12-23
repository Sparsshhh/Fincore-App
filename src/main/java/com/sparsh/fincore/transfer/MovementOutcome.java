package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.ErrorCode;

/**
 * Two shapes. A business rejection is returned, never thrown: a thrown runtime exception
 * would roll back the FAILED transaction row.
 */
public sealed interface MovementOutcome {

    record Completed(Transaction transaction) implements MovementOutcome {
    }

    /** `detail` is an extra line for this first answer only (the room left), or null. It is not stored. */
    record Rejected(Transaction transaction, ErrorCode reason, String detail) implements MovementOutcome {
    }
}
