#!/usr/bin/env bash
# Empties the FinCore data in the LOCAL Docker Compose database and keeps the schema, so you can start from a clean
# slate without recreating the volume. For local development only.
#
#   scripts/reset-local-data.sh             shows what will be deleted, asks you to type "reset", then deletes
#   scripts/reset-local-data.sh --dry-run   only shows the row counts, changes nothing
#   scripts/reset-local-data.sh --yes       deletes without asking (for scripts)
#
# What is deleted: every user (with their wallets, transactions, ledger entries) and every audit and login-lockout row.
# Deleting a user also signs them out everywhere (refresh_tokens).
# What is kept: the schema, Flyway's history, and the seeded SYSTEM user and system wallet (deposits and withdrawals
# need them, all its shards: decision 0034); every shard's balance is put back to 0, so the books balance again.
#
# It must run as the OWNER account (FINCORE_MIGRATION_USER from .env), because since decision 0031 the application
# account cannot delete ledger or audit rows on purpose. It only talks to the Compose service "mysql" of this project
# (a database you did not start with docker compose is never touched), and it never prints a password.
# The app does not have to be stopped, but its rate-limit counters live in memory: restart it to clear those too.
set -euo pipefail
cd "$(dirname "$0")/.."

MODE=ask
for arg in "$@"; do
  case "$arg" in
    --dry-run) MODE=dry ;;
    --yes) MODE=yes ;;
    -h|--help) sed -n '2,18p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg (use --dry-run, --yes or --help)" >&2; exit 2 ;;
  esac
done

[ -f .env ] || { echo "No .env here. Create it with scripts/init-env.sh first." >&2; exit 1; }
set -a; . ./.env; set +a
: "${FINCORE_MIGRATION_USER:?FINCORE_MIGRATION_USER is not set in .env}"
: "${FINCORE_MIGRATION_PASSWORD:?FINCORE_MIGRATION_PASSWORD is not set in .env}"
export MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-unused}" FINCORE_DB_PASSWORD="${FINCORE_DB_PASSWORD:-unused}" \
       FINCORE_JWT_SECRET="${FINCORE_JWT_SECRET:-unused}"   # compose insists these exist; this script never uses them

CONTAINER="$(docker compose ps -q mysql || true)"
if [ -z "$CONTAINER" ] || [ "$(docker inspect -f '{{.State.Running}}' "$CONTAINER")" != true ]; then
  echo "The Compose MySQL is not running. Start it first (scripts/run-local.sh or: docker compose up -d mysql)." >&2
  exit 1
fi

# The password goes in through the environment of the exec, not on the command line (which others could list).
# Callers that use -e must redirect stdin from /dev/null: docker exec would otherwise swallow the user's typed answer.
mysql_owner() {
  docker compose exec -T -e MYSQL_PWD="$FINCORE_MIGRATION_PASSWORD" mysql \
    mysql -u"$FINCORE_MIGRATION_USER" --batch --raw "$@" fincore
}

COUNTS_SQL="
SELECT 'users (not the system user)'         AS what, COUNT(*) AS rows_ FROM users WHERE role <> 'SYSTEM'
UNION ALL SELECT 'wallets (not the system wallet)', COUNT(*) FROM wallets WHERE type <> 'SYSTEM'
UNION ALL SELECT 'transactions',   COUNT(*) FROM transactions
UNION ALL SELECT 'ledger_entries', COUNT(*) FROM ledger_entries
UNION ALL SELECT 'audit_logs',     COUNT(*) FROM audit_logs
UNION ALL SELECT 'login_throttle', COUNT(*) FROM login_throttle;"

echo "Database: Compose service 'mysql', schema 'fincore', as $FINCORE_MIGRATION_USER"
echo "Rows that would be deleted:"
mysql_owner -e "$COUNTS_SQL" </dev/null | column -t -s $'\t'

[ "$MODE" = dry ] && { echo "(dry run: nothing changed)"; exit 0; }

if [ "$MODE" = ask ]; then
  printf 'This permanently deletes the rows above. Type "reset" to continue: '
  read -r answer || answer=""
  [ "$answer" = reset ] || { echo "Cancelled, nothing changed."; exit 1; }
fi

# One transaction: either everything below happens or nothing does. Children before parents (foreign keys).
mysql_owner <<'SQL'
START TRANSACTION;
DELETE FROM audit_logs;
DELETE FROM login_throttle;
DELETE FROM ledger_entries;
DELETE FROM transactions;
DELETE FROM wallets WHERE type <> 'SYSTEM';
DELETE FROM users   WHERE role <> 'SYSTEM';
UPDATE wallets SET balance = 0 WHERE type = 'SYSTEM';
COMMIT;
SQL

echo "Done. Rows left:"
mysql_owner -e "$COUNTS_SQL
SELECT 'system user kept' AS what, CAST(COUNT(*) AS CHAR) AS value_ FROM users WHERE role = 'SYSTEM'
UNION ALL SELECT 'system wallet shards kept', CAST(COUNT(*) AS CHAR) FROM wallets WHERE type = 'SYSTEM'
UNION ALL SELECT 'system wallet balance (all shards)', CAST(COALESCE(SUM(balance), 0) AS CHAR) FROM wallets WHERE type = 'SYSTEM';" </dev/null | column -t -s $'\t'
