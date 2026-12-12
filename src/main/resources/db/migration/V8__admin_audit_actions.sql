-- Decision 0047: an operator can change a user's status or clear a login lockout, and each is audited.
ALTER TABLE audit_logs DROP CHECK ck_audit_action;
ALTER TABLE audit_logs ADD CONSTRAINT ck_audit_action CHECK (action IN (
    'USER_REGISTERED', 'LOGIN_SUCCESS', 'LOGIN_FAILED', 'LOGIN_LOCKED',
    'MOVEMENT_COMPLETED', 'MOVEMENT_FAILED', 'RECONCILIATION_MISMATCH',
    'ADMIN_USER_STATUS_CHANGED', 'ADMIN_LOGIN_UNLOCKED'));
