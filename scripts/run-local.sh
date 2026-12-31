#!/usr/bin/env bash
# Runs FinCore on this machine without building a Docker image for the app: MySQL in Docker (host port 3307, so it
# never touches a MySQL you already run on 3306), and the app from target/fincore.jar (build it first: mvn package).
# Secrets come from .env (create it with scripts/init-env.sh). Demo deposits are ON here so the API can be tried
# end to end; they are off by default everywhere else (decision 0031).
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a
export FINCORE_MYSQL_PORT="${FINCORE_MYSQL_PORT:-3307}"
# This machine only: demo deposits are on and traffic is plain HTTP, so the network has no business reaching it.
# To try it from another device on a network you trust: SERVER_ADDRESS=0.0.0.0 ./scripts/run-local.sh
export SERVER_ADDRESS="${SERVER_ADDRESS:-127.0.0.1}"

docker compose up -d --build mysql
echo "Waiting for MySQL to be healthy..."
for _ in $(seq 1 60); do
  [ "$(docker inspect -f '{{.State.Health.Status}}' "$(docker compose ps -q mysql)" 2>/dev/null)" = healthy ] && break
  sleep 2
done

export FINCORE_DB_URL="jdbc:mysql://127.0.0.1:${FINCORE_MYSQL_PORT}/fincore?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
export FINCORE_DEMO_DEPOSITS_ENABLED=true
export FINCORE_SECURE_COOKIE=false   # plain HTTP: Safari would drop the cookie that keeps you signed in (decision 0058)
# No system Java on some machines. Prefer a JDK 21 in ~/.jdks, the version the Docker image runs (decision 0038),
# then the JDK that ships with IntelliJ IDEA on macOS (newer, so it may behave differently from production).
for candidate in "$HOME/.jdks/temurin-21/Contents/Home" "/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"; do
  [ -z "${JAVA_HOME:-}" ] && [ -x "$candidate/bin/java" ] && JAVA_HOME="$candidate"
done
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
# Decision 0045: migrate first, as the owner, in a run that exits; then start the service WITHOUT the owner password,
# so the process that answers requests cannot alter the schema or the ledger.
"$JAVA_BIN" -jar target/fincore.jar --fincore.migrate-only=true --server.port=0
exec env -u FINCORE_MIGRATION_USER -u FINCORE_MIGRATION_PASSWORD FINCORE_FLYWAY_ENABLED=false \
  "$JAVA_BIN" -jar target/fincore.jar
