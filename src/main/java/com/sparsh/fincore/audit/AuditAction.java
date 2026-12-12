package com.sparsh.fincore.audit;

public enum AuditAction {
    USER_REGISTERED,
    LOGIN_SUCCESS,
    LOGIN_FAILED,
    LOGIN_LOCKED,
    MOVEMENT_COMPLETED,
    MOVEMENT_FAILED,
    RECONCILIATION_MISMATCH
}
