#!/usr/bin/env bash
# The nightly clean-up of the public demo (decision 0061): DELETES EVERY ACCOUNT AND PAYMENT. It runs as a job of its own
# with the owner account, so the service that answers requests never holds that password.
set -euo pipefail
: "${FINCORE_DB_HOST:?}" "${FINCORE_MIGRATION_USER:?}" "${FINCORE_MIGRATION_PASSWORD:?}" "${FINCORE_DB_CA:?the CA certificate of the database}"
# Two settings on purpose: a wrong FINCORE_DB_HOST alone must not be enough to empty a database.
[[ "${FINCORE_RESET_DELETES_EVERYTHING:-}" = yes ]] || { echo "Set FINCORE_RESET_DELETES_EVERYTHING=yes to run this." >&2; exit 1; }
CA="$(mktemp)"
printf '%s\n' "$FINCORE_DB_CA" > "$CA"
MYSQL_PWD="$FINCORE_MIGRATION_PASSWORD" mysql -h "$FINCORE_DB_HOST" -u "$FINCORE_MIGRATION_USER" \
  --ssl-mode=VERIFY_CA --ssl-ca="$CA" "${MYSQL_DATABASE:-fincore}" < /usr/local/share/fincore/reset.sql
echo "Demo data cleared."
