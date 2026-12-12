#!/usr/bin/env bash
# Runs once, when MySQL first creates its data directory (the official image runs everything in
# /docker-entrypoint-initdb.d at that moment, as root). Creates the two accounts FinCore uses (decision 0031):
#   migration user  all rights on the FinCore schema; used only while Flyway migrates at startup
#   application user  NO rights yet; the application's migration step grants it only what it needs
#                     (src/main/resources/db/grants/afterMigrate.sql), so the ledger cannot be edited by the app.
# Names and passwords come from the environment (compose passes them from .env). Passwords must not contain a
# single quote; scripts/init-env.sh generates hex, which is safe.
set -euo pipefail

: "${MYSQL_DATABASE:?}" "${MYSQL_ROOT_PASSWORD:?}"
: "${FINCORE_MIGRATION_USER:?}" "${FINCORE_MIGRATION_PASSWORD:?}"
: "${FINCORE_DB_USER:?}" "${FINCORE_DB_PASSWORD:?}"

mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE USER '${FINCORE_MIGRATION_USER}'@'%' IDENTIFIED BY '${FINCORE_MIGRATION_PASSWORD}';
GRANT ALL PRIVILEGES ON \`${MYSQL_DATABASE}\`.* TO '${FINCORE_MIGRATION_USER}'@'%' WITH GRANT OPTION;
CREATE USER '${FINCORE_DB_USER}'@'%' IDENTIFIED BY '${FINCORE_DB_PASSWORD}';
SQL
