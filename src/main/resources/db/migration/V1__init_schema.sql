-- FinCore v1 schema. Never edit this file once it has run anywhere: add a new V<n> file instead.
-- Strings are VARCHAR (not CHAR) so Hibernate's schema validation matches String fields.
-- Enum columns are VARCHAR plus CHECK, matching @Enumerated(EnumType.STRING).

CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(10)  NOT NULL,
    status        VARCHAR(10)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_role   CHECK (role   IN ('USER', 'ADMIN', 'SYSTEM')),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
) ENGINE = InnoDB;

CREATE TABLE wallets (
    id         BIGINT         NOT NULL AUTO_INCREMENT,
    user_id    BIGINT         NOT NULL,
    type       VARCHAR(10)    NOT NULL,
    currency   VARCHAR(3)     NOT NULL,
    balance    DECIMAL(19, 4) NOT NULL DEFAULT 0,
    created_at DATETIME(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_wallets_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uq_wallets_user_currency UNIQUE (user_id, currency),
    CONSTRAINT ck_wallets_type CHECK (type IN ('USER', 'SYSTEM')),
    -- Only the system wallet may go negative.
    CONSTRAINT ck_wallets_balance CHECK (type = 'SYSTEM' OR balance >= 0)
) ENGINE = InnoDB;

CREATE TABLE transactions (
    id                 BIGINT         NOT NULL AUTO_INCREMENT,
    type               VARCHAR(12)    NOT NULL,
    status             VARCHAR(10)    NOT NULL,
    sender_wallet_id   BIGINT         NOT NULL,
    receiver_wallet_id BIGINT         NOT NULL,
    amount             DECIMAL(19, 4) NOT NULL,
    currency           VARCHAR(3)     NOT NULL,
    initiated_by       BIGINT         NOT NULL,
    idempotency_key    VARCHAR(64)    NOT NULL,
    request_hash       VARCHAR(64)    NOT NULL,
    failure_reason     VARCHAR(100)   NULL,
    created_at         DATETIME(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    completed_at       DATETIME(6)    NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_transactions_sender    FOREIGN KEY (sender_wallet_id)   REFERENCES wallets (id),
    CONSTRAINT fk_transactions_receiver  FOREIGN KEY (receiver_wallet_id) REFERENCES wallets (id),
    CONSTRAINT fk_transactions_initiator FOREIGN KEY (initiated_by)       REFERENCES users (id),
    -- Same key may be used by different users; the code looks for this constraint name on a duplicate.
    CONSTRAINT uq_transactions_idem UNIQUE (initiated_by, idempotency_key),
    CONSTRAINT ck_transactions_type   CHECK (type   IN ('TRANSFER', 'DEPOSIT', 'WITHDRAWAL')),
    CONSTRAINT ck_transactions_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_transactions_amount CHECK (amount > 0),
    CONSTRAINT ck_transactions_distinct_wallets CHECK (sender_wallet_id <> receiver_wallet_id),
    CONSTRAINT ck_transactions_failure CHECK (failure_reason IS NULL OR status = 'FAILED')
) ENGINE = InnoDB;

-- History reads: sender side and receiver side, newest first.
CREATE INDEX idx_transactions_sender   ON transactions (sender_wallet_id,   created_at);
CREATE INDEX idx_transactions_receiver ON transactions (receiver_wallet_id, created_at);

CREATE TABLE ledger_entries (
    id             BIGINT         NOT NULL AUTO_INCREMENT,
    transaction_id BIGINT         NOT NULL,
    wallet_id      BIGINT         NOT NULL,
    direction      VARCHAR(6)     NOT NULL,
    amount         DECIMAL(19, 4) NOT NULL,
    balance_after  DECIMAL(19, 4) NOT NULL,
    created_at     DATETIME(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT fk_ledger_wallet      FOREIGN KEY (wallet_id)      REFERENCES wallets (id),
    -- Exactly one DEBIT and one CREDIT per transaction: a second debit is rejected here.
    CONSTRAINT uq_ledger_txn_direction UNIQUE (transaction_id, direction),
    CONSTRAINT ck_ledger_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_ledger_amount    CHECK (amount > 0)
) ENGINE = InnoDB;

-- Statement and "newest entry of a wallet" lookups.
CREATE INDEX idx_ledger_wallet ON ledger_entries (wallet_id, id);

CREATE TABLE audit_logs (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    user_id    BIGINT      NULL,            -- null for a failed login with an unknown email
    action     VARCHAR(30) NOT NULL,
    ip_address VARCHAR(45) NULL,
    metadata   JSON        NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_audit_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_audit_action CHECK (action IN (
        'USER_REGISTERED', 'LOGIN_SUCCESS', 'LOGIN_FAILED',
        'MOVEMENT_COMPLETED', 'MOVEMENT_FAILED', 'RECONCILIATION_MISMATCH'))
) ENGINE = InnoDB;

CREATE INDEX idx_audit_created ON audit_logs (created_at);
