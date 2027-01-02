-- Empties FinCore and puts three people in it to send demo money to (decision 0061). Used by reset-demo (the public
-- demo, every night) and by scripts/reset-local-data.sh. Run it as the OWNER account: the service may not delete this.
-- It never edits or removes single ledger rows. The whole book goes, with every balance, so what is left still balances.
-- One transaction: either everything below happens or nothing does. Children before parents (foreign keys); deleting a
-- user also ends their sign-ins (refresh_tokens).
START TRANSACTION;
DELETE FROM audit_logs;  -- NOSONAR no WHERE on purpose: the whole table goes
DELETE FROM login_throttle;  -- NOSONAR no WHERE on purpose: the whole table goes
DELETE FROM ledger_entries;  -- NOSONAR no WHERE on purpose: the whole table goes
DELETE FROM transactions;  -- NOSONAR no WHERE on purpose: the whole table goes
DELETE FROM wallets WHERE type <> 'SYSTEM';  -- NOSONAR plain SQL has no constants for repeated words
DELETE FROM users   WHERE role <> 'SYSTEM';
UPDATE wallets SET balance = 0 WHERE type = 'SYSTEM';
-- '!' is not a password hash, so nobody can sign in as them. The web app offers them to guests (frontend/src/guest.ts).
INSERT INTO users (email, password_hash, role, status) VALUES
    ('asha@demo.example', '!', 'USER', 'ACTIVE'),  -- NOSONAR plain SQL has no constants for repeated words
    ('kabir@demo.example', '!', 'USER', 'ACTIVE'),
    ('meera@demo.example', '!', 'USER', 'ACTIVE');
INSERT INTO wallets (user_id, type, currency) SELECT id, 'USER', 'INR' FROM users WHERE role <> 'SYSTEM';
COMMIT;
