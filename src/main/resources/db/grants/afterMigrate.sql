-- Runs after EVERY start, as the migration (owner) user, but only when the application connects as a different,
-- less privileged user (see SplitDatabaseUsers and decision 0031). Safe to run again: GRANT is idempotent.
--
-- The application user gets exactly what the code does and nothing more:
--   * ledger_entries and audit_logs: read and add rows. Never UPDATE, never DELETE. "The ledger is never edited"
--     is therefore enforced by the database, not only by the code behaving, so a bug or an injected statement in
--     the application cannot rewrite history.
--   * users: read and add. The application never changes or removes a user row.
--   * wallets and transactions: read, add and update (the balance and the PENDING to COMPLETED step).
--   * login_throttle (decision 0032) is the one table the service may also DELETE from: it holds only the
--     temporary lockout counters, which a successful login clears and a nightly-style job tidies. It is not history.
--   * no DELETE (except login_throttle), DROP, ALTER, CREATE, TRUNCATE or GRANT anywhere, and no access to
--     flyway_schema_history.
-- A new table gets NO access until it is listed here, which is the safe way round.
GRANT SELECT, INSERT         ON `${flyway:defaultSchema}`.users          TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.wallets        TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.transactions   TO '${app_user}'@'%';
GRANT SELECT, INSERT         ON `${flyway:defaultSchema}`.ledger_entries TO '${app_user}'@'%';
GRANT SELECT, INSERT         ON `${flyway:defaultSchema}`.audit_logs     TO '${app_user}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.login_throttle TO '${app_user}'@'%';
