-- Decision 0034. The system wallet is the other side of every deposit and withdrawal, so every one of them locked the
-- same row and they ran one at a time across ALL users. It is split into 16 shards: rows of the same system user
-- and currency, told apart by `shard`. A movement locks only the shard its user maps to (user wallet id mod the
-- number of shards), so users on different shards no longer wait for each other.
--
-- The books are unchanged: the platform's position is the SUM of its shards, and every reconciliation check already
-- works per wallet or over the whole ledger. The existing system wallet becomes shard 0 and keeps its id, balance and
-- ledger history; the new shards start at 0, so the ledger still sums to zero.

-- 1. The shard number. User wallets are always shard 0.
ALTER TABLE wallets
    ADD COLUMN shard INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_wallets_shard CHECK (shard BETWEEN 0 AND 255 AND (type = 'SYSTEM' OR shard = 0));

-- 2. One wallet per user, currency AND shard. The new unique index is added before the old one is dropped: the old
--    one also serves the foreign key on user_id, and MySQL refuses to drop it until another index can.
ALTER TABLE wallets ADD CONSTRAINT uq_wallets_user_currency_shard UNIQUE (user_id, currency, shard);
ALTER TABLE wallets DROP INDEX uq_wallets_user_currency;

-- 3. At most one system wallet per currency AND shard (V3 allowed one per currency).
ALTER TABLE wallets ADD CONSTRAINT uq_wallets_one_system_per_currency_shard UNIQUE (system_currency, shard);
ALTER TABLE wallets DROP INDEX uq_wallets_one_system_per_currency;

-- 4. Shards 1 to 15 for every currency that has a system wallet. A recursive CTE, so the count is written once.
INSERT INTO wallets (user_id, type, currency, balance, shard)
WITH RECURSIVE shards (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM shards WHERE n < 15)
SELECT w.user_id, 'SYSTEM', w.currency, 0, s.n
FROM wallets w CROSS JOIN shards s
WHERE w.type = 'SYSTEM' AND w.shard = 0;
