-- Decision 0032: login lockout. One row per login identifier that has recently tried to log in.
-- key_hash is the SHA-256 (hex) of the normalised email, NOT the email itself: whatever was typed into the email
-- box (sometimes a password) is never stored, and an unknown email gets a row exactly like a known one, so the
-- lockout cannot be used to find out which emails are registered.
-- attempts counts login attempts in the current window (an attempt is counted BEFORE the password is checked,
-- so a burst of parallel guesses cannot all slip through). A successful login deletes the row.
CREATE TABLE login_throttle (
    key_hash          CHAR(64)    NOT NULL,
    attempts          INT         NOT NULL,
    window_started_at DATETIME(6) NOT NULL,
    locked_until      DATETIME(6) NULL,
    PRIMARY KEY (key_hash),
    CONSTRAINT ck_login_throttle_attempts CHECK (attempts >= 0)
) ENGINE = InnoDB;

-- The clean-up job finds rows whose window has long ended.
CREATE INDEX idx_login_throttle_window ON login_throttle (window_started_at);

-- The audit log gets one new event: the moment an account becomes locked (blocked attempts are not logged one by
-- one, so an attacker cannot use them to fill the append-only table).
ALTER TABLE audit_logs DROP CHECK ck_audit_action;
ALTER TABLE audit_logs ADD CONSTRAINT ck_audit_action CHECK (action IN (
    'USER_REGISTERED', 'LOGIN_SUCCESS', 'LOGIN_FAILED', 'LOGIN_LOCKED',
    'MOVEMENT_COMPLETED', 'MOVEMENT_FAILED', 'RECONCILIATION_MISMATCH'));
