# Running FinCore

[Back to the README](../README.md)

## With Docker

You need Docker. Nothing else (no Java, no Maven).

```bash
./scripts/init-env.sh        # once: creates .env with random secrets (git-ignored)
docker compose up --build    # MySQL 8.4 and the app; ready in about 15 seconds
```

**To try the money flow you must switch on demo deposits.** The deposit endpoint creates money out of nothing, so it does not exist unless you ask for it (decision 0031). Put `FINCORE_DEMO_DEPOSITS_ENABLED=true` in `.env` before `docker compose up`. Even then one deposit is limited to ₹10,000 and top-ups to ₹2,00,000 in a calendar month. Separately, a wallet never holds more than ₹2,00,000, however the money arrives (decision 0050). With the default (off) the path answers 404 and is absent from the API documentation.

Then open **http://localhost:8080** for the web app: create an account (or press **Try it as a guest**), add money, send it, and read your history and statement. The three people a guest is offered exist only after `scripts/reset-local-data.sh`, which deletes everything else. To call the API directly instead, open **http://localhost:8080/swagger-ui/index.html**, register and log in with the two public endpoints, press **Authorize**, paste the access token, and every other endpoint works. Money movements need an `Idempotency-Key` header (any UUID).

- Health: `curl localhost:8080/actuator/health`
- Stop: `docker compose down`. Wipe the data too: `docker compose down -v`.
- Data made with MySQL 8.0 is upgraded to 8.4 on the next start and cannot go back. Dump it first if you need it (decision 0051).
- If port 3306 is already in use (for example you run MySQL locally), put `FINCORE_MYSQL_PORT=3307` in `.env`.
- **Two database accounts.** On the first start MySQL creates an *owner* account (`fincore_owner`, used only while the schema is migrated at startup) and an *application* account (`fincore_app`, used by the running service). The application account can read and add ledger and audit rows but can never update or delete them, can update only a few named columns elsewhere (a balance, a status), and cannot change the schema (decisions 0031 and 0047). The accounts are created only when the data volume is first created: if you have an older volume from before this change, run `docker compose down -v` once (this deletes the data) and start again.

## Try it from the command line

```bash
B=http://localhost:8080/api/v1; J='Content-Type: application/json'
curl -X POST $B/auth/register -H "$J" -d '{"email":"a@example.com","password":"a-long-password"}'
curl -X POST $B/auth/register -H "$J" -d '{"email":"b@example.com","password":"a-long-password"}'
TOKEN=$(curl -s -X POST $B/auth/login -H "$J" -d '{"email":"a@example.com","password":"a-long-password"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
# needs FINCORE_DEMO_DEPOSITS_ENABLED=true (see above); amounts are sent and returned as strings
curl -X POST $B/wallet/deposit -H "Authorization: Bearer $TOKEN" -H "$J" -H "Idempotency-Key: $(uuidgen)" -d '{"amount":"100.00"}'
curl -X POST $B/transfers      -H "Authorization: Bearer $TOKEN" -H "$J" -H "Idempotency-Key: $(uuidgen)" -d '{"receiverEmail":"b@example.com","amount":"30.00"}'
curl $B/transactions -H "Authorization: Bearer $TOKEN"
```

## Develop without Docker for the app

Needs Java 21 and Maven. The build refuses any other Java version (decision 0038), because production runs 21 and a newer JDK once hid a bug that only Java 21 has.

```bash
./scripts/init-env.sh
docker compose up -d mysql
set -a; source .env; set +a
mvn spring-boot:run          # uses FINCORE_DB_URL if set, else localhost:3306
mvn verify                   # all tests; the integration tests start their own MySQL (needs Docker)
```

For the web app on its own, see [The web app](web-app.md).

## Run locally, and start over

`scripts/run-local.sh` starts MySQL in Docker (host port 3307) and the built jar (`npm run build` in `frontend/`, then `mvn package`), with demo deposits on. Then open http://localhost:8080 for the web app, or http://localhost:8080/swagger-ui.html to try the API. It listens on this machine only; set `SERVER_ADDRESS=0.0.0.0` to reach it from another device on a network you trust.

`scripts/reset-local-data.sh` empties the local database and keeps the schema, for a clean slate. It deletes every user, wallet, transaction, ledger entry, audit row and lockout counter, keeps the seeded system user and system wallet, and puts the system wallet's balance back to 0 so the books balance on an empty ledger. It also creates three people (`asha`, `kabir` and `meera` at `demo.example`) for a guest account to send money to. It runs as the owner account (the application account cannot delete ledger or audit rows, decision 0031), only against the Compose `mysql` service, and runs as one transaction. Restart the app afterwards to clear its in-memory rate-limit counters.

```bash
scripts/reset-local-data.sh --dry-run   # show the row counts, change nothing
scripts/reset-local-data.sh             # asks you to type "reset"
scripts/reset-local-data.sh --yes       # no question (for scripts)
```

## Configuration

Everything secret or environment-specific comes from environment variables. The repository contains no secrets, and the startup scripts refuse to run with empty ones.

| Variable | Meaning |
|---|---|
| `FINCORE_DB_PASSWORD`, `FINCORE_MIGRATION_PASSWORD`, `MYSQL_ROOT_PASSWORD` | Database passwords (no defaults). The application and migration accounts are different (decision 0031) |
| `FINCORE_MIGRATION_USER` | The account that migrates the schema. Only the one-shot `migrate` step gets it (decision 0045); the running service does not. Leave unset on a laptop with one database account (the app then uses one account for both, without the ledger protection) |
| `FINCORE_FLYWAY_ENABLED` | `false` for the service that answers requests, so it never migrates and never needs the owner password. Compose and `run-local.sh` set it for you |
| `FINCORE_DEMO_DEPOSITS_ENABLED` | `true` turns on the money-from-nothing demo deposit endpoint. Default `false` |
| `FINCORE_SECURE_COOKIE` | `true` (the default) sends the refresh cookie over HTTPS only. `run-local.sh` sets `false`, because it serves plain HTTP |
| `FINCORE_JWT_SECRET` | Token signing key, at least 32 random bytes (no default) |
| `FINCORE_DB_URL`, `FINCORE_DB_USER` | Database location and the application's account (defaults for local development) |
| `FINCORE_MYSQL_PORT` | Host port for MySQL in Docker Compose (default 3306) |
| `FINCORE_DB_CA` | The database's CA certificate as PEM text, for a connection with `sslMode=VERIFY_CA` ([hosting guide](hosting.md)). Unset locally |
| `PORT` | The port the app listens on (default 8080) |
| `FINCORE_RECONCILIATION_CRON` | Schedule of the reconciliation job (default `0 0 2 * * *`, UTC) |

The database, the JVM and the JDBC connection all run in UTC.
