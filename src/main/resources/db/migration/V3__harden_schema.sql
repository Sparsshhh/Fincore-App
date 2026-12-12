-- Hardening found in the independent review. V1 and V2 are never edited once they have run;
-- changes go in a new versioned file like this one.

-- 1. Exact matching. The default collation (utf8mb4_0900_ai_ci) ignores case and accents, so the
--    keys "A1" and "a1" counted as the same idempotency key, and "jose@x.com" matched "josé@x.com".
--    Emails are lowercased in Java, so a binary collation only adds exactness.
ALTER TABLE users
    MODIFY email VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;

ALTER TABLE transactions
    MODIFY idempotency_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL;

-- 2. completed_at is set exactly when the status is COMPLETED.
ALTER TABLE transactions
    ADD CONSTRAINT ck_transactions_completed CHECK (
        (status = 'COMPLETED' AND completed_at IS NOT NULL)
        OR (status <> 'COMPLETED' AND completed_at IS NULL));

-- 3. At most one SYSTEM wallet per currency. The generated column is NULL for user wallets,
--    and a unique index allows many NULLs, so only SYSTEM rows compete.
ALTER TABLE wallets
    ADD COLUMN system_currency VARCHAR(3)
        GENERATED ALWAYS AS (CASE WHEN type = 'SYSTEM' THEN currency END) VIRTUAL,
    ADD CONSTRAINT uq_wallets_one_system_per_currency UNIQUE (system_currency);
