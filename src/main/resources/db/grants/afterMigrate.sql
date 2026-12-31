-- Runs after EVERY start, as the migration (owner) user, but only when the application connects as a different,
-- less privileged user (see SplitDatabaseUsers and decision 0031). Safe to run again: GRANT is idempotent.
--
-- The application user gets exactly what the code does and nothing more:
--   * ledger_entries and audit_logs: read and add rows. Never UPDATE, never DELETE. "The ledger is never edited"
--     is therefore enforced by the database, not only by the code behaving, so a bug or an injected statement in
--     the application cannot rewrite history.
--   * users: read and add, and update the status column only (operator controls).
--   * wallets and transactions: read, add, and update only the columns that change: a wallet's balance and
--     spending limit, and a transaction's status, failure reason and completion time (the PENDING to COMPLETED step).
--   * login_throttle (decision 0032) and refresh_tokens (0058) are the two tables the service may also DELETE from:
--     lockout counters and signed-in browsers, which come to an end and are tidied by a job. They are not history.
--   * no DELETE (except those two), DROP, ALTER, CREATE, TRUNCATE or GRANT anywhere, and no access to
--     flyway_schema_history.
-- A new table gets NO access until it is listed here, which is the safe way round.
-- Column-level UPDATE (decision 0047): even on the tables it may update, the service can change only the columns
-- the code changes. It cannot alter a wallet's owner or currency, a transaction's amount, parties or key, or a
-- user's email, password hash or role. (The entities mark every other column updatable = false to match.)
-- This script only ever adds (decision 0048). It runs while the service may be answering requests, and a REVOKE
-- followed by a GRANT leaves a moment with neither: a REVOKE on a table also removes its column grants.
-- So taking a permission away is done once, by hand, with the service stopped. A database set up before decision
-- 0047 still has table-wide UPDATE: as the owner, REVOKE UPDATE on users, wallets and transactions from the
-- application user, then run the migrate step again to restore the column grants.
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.users          TO '${app_user}'@'%';
GRANT UPDATE (status) ON `${flyway:defaultSchema}`.users         TO '${app_user}'@'%';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.wallets        TO '${app_user}'@'%';
GRANT UPDATE (balance, spending_limit) ON `${flyway:defaultSchema}`.wallets TO '${app_user}'@'%';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.transactions   TO '${app_user}'@'%';
GRANT UPDATE (status, failure_reason, completed_at) ON `${flyway:defaultSchema}`.transactions TO '${app_user}'@'%';
GRANT SELECT, INSERT         ON `${flyway:defaultSchema}`.ledger_entries TO '${app_user}'@'%';
GRANT SELECT, INSERT         ON `${flyway:defaultSchema}`.audit_logs     TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.login_throttle TO '${app_user}'@'%';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.refresh_tokens TO '${app_user}'@'%';
GRANT UPDATE (used_at) ON `${flyway:defaultSchema}`.refresh_tokens TO '${app_user}'@'%';
