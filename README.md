# FinCore

[![CI](https://github.com/Sparsshhh/Fincore-App/actions/workflows/ci.yml/badge.svg)](https://github.com/Sparsshhh/Fincore-App/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

A digital wallet backend built on a **double-entry ledger**. Users register, hold an INR wallet, deposit, withdraw and send money to each other. The point of the project is one claim, and the tests exist to prove it:

> Money moves correctly under concurrency, client retries and failure.

Java 21, Spring Boot, MySQL 8.4. One modular service, one database, and a React web app served by the same jar (decisions 0036, 0039).

**Status: v1 is complete (milestones 0 to 5).** 446 backend tests pass on Java 21: 103 unit tests and 343 integration tests that run against a real MySQL 8.4 started by Testcontainers. It has not been deployed anywhere. The GitHub Actions pipeline (web tests and build, all backend tests, Docker image build) passes on GitHub. See [What is and is not verified](#what-is-and-is-not-verified).

## Screenshots

| Sign in | Home: the cards, the balance and the latest payments |
| --- | --- |
| ![Sign in](docs/screenshots/sign-in.jpg) | ![Home](docs/screenshots/home.jpg) |

| Send money, with an optional note | Light mode, with the People card in front |
| --- | --- |
| ![Send money](docs/screenshots/send.jpg) | ![People card in light mode](docs/screenshots/people.jpg) |

| The last 30 days: day by day, where it went, and the monthly limit | Statement: one month, saved as PDF or spreadsheet |
| --- | --- |
| ![Last 30 days](docs/screenshots/spending.jpg) | ![Statement](docs/screenshots/statement.jpg) |

## Architecture

One Spring Boot service serves the API and the React app from the same jar, in front of one MySQL database.

```mermaid
flowchart LR
    Browser["React web app<br/>(TypeScript, Vite)"] -->|"JSON over HTTP, JWT"| Filters
    subgraph App["Spring Boot service (Java 21)"]
        Filters["Filters: request id, encoded-path check,<br/>IP rate limit, JWT, per-user rate limit"] --> Controllers
        Controllers --> Service["MovementService<br/>idempotency lookup, request hash"]
        Service --> Executor["MovementExecutor<br/>one database transaction"]
        Recon["Reconciliation job<br/>nightly, five checks"]
        Metrics["Prometheus metrics"]
    end
    Executor --> DB[("MySQL 8.4<br/>users, wallets, transactions,<br/>ledger entries, audit log")]
    Recon --> DB
```

What happens on a transfer, and why retries and concurrent requests are safe:

```mermaid
sequenceDiagram
    participant C as Client
    participant S as MovementService
    participant X as MovementExecutor (one DB transaction)
    participant D as MySQL
    C->>S: POST /transfers with Idempotency-Key
    S->>D: seen this key before?
    alt same key, same request
        D-->>S: stored result
        S-->>C: the same response again, nothing runs
    else new key
        S->>X: execute(command)
        X->>D: lock both wallets, lower id first
        X->>D: insert PENDING transaction
        X->>X: check rules on the locked rows (active, currency, balance)
        X->>D: update both balances, write a DEBIT and a CREDIT ledger entry
        X->>D: mark COMPLETED, commit
        S-->>C: 200 with the transaction
    end
```

The two ledger entries always sum to zero, and the nightly reconciliation job checks that across the whole ledger. Details are in [How money stays correct](#how-money-stays-correct).

## Quick start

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

### Try it from the command line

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

### Develop without Docker for the app

Needs Java 21 and Maven. The build refuses any other Java version (decision 0038), because production runs 21 and a newer JDK once hid a bug that only Java 21 has.

```bash
./scripts/init-env.sh
docker compose up -d mysql
set -a; source .env; set +a
mvn spring-boot:run          # uses FINCORE_DB_URL if set, else localhost:3306
mvn verify                   # all tests; the integration tests start their own MySQL (needs Docker)
```

### The web app (decision 0036)

React 19 and TypeScript, built with Vite, in `frontend/`. `npm run build` writes `frontend/dist`, and Maven packs it into the jar, so the jar serves the page at `/` and the API from one origin (no CORS). Without a build the jar simply has no page; the API is unaffected. The Docker image builds it in its own stage.

```bash
cd frontend
npm ci                       # once
npm test                     # unit tests (Vitest)
npm run build                # type check and production build into frontend/dist
npm run dev                  # http://localhost:5173 with hot reload; /api is proxied to the app on 8080
```

Then `mvn package` (from the project root) puts the build into `target/fincore.jar`. The web app looks like a phone wallet (decision 0054). Home is a stack of four cards: FinCore Cash with the balance (which can be hidden), the people you paid, money in and out for the last 30 days with a bar per day, a ring of where it went and an optional monthly limit (`GET /api/v1/wallet/summary` and `/spending`), and the statement. Tapping a card brings it to the front and shows what belongs to it. Send, Add and Withdraw open as a sheet over the wallet, with recent people, quick amounts and an amount you can type. Activity is grouped by day, with a search (person, note or amount), a filter and a detail view for each payment. The statement can be read for one month and saved as a PDF (through the browser's print window) or a spreadsheet file (CSV). Both lists are read page by page with the server's cursor. Two buttons at the top switch between light and dark, and turn the mirror (glass and reflections) on and off; both choices are remembered on the device. The rolling balance is copied from [React Bits](https://reactbits.dev) (licence in `frontend/src/components/reactbits/`).

How it handles money and sessions:
- **Amounts stay strings.** The form only checks their shape (at most 2 decimals, 0.01 to 1,000,000,000.00) and the server checks again. The few sums the page makes itself (quick amounts adding up, "where it went") are done in whole paise.
- **Retries are safe.** Each payment gets its own `Idempotency-Key`, kept in the tab until the server gives a definite answer. After a network failure, a 5xx, a 429 or an expired sign-in the same payment reuses it, even if other payments were made in between, so confirming again returns the stored result instead of moving money twice, and the success screen says it went through only once.
- **The access token lives in memory only**, never in `localStorage`, so a script injected into the page cannot read it from storage. A browser stays signed in for 7 days through a refresh token in an `HttpOnly`, `SameSite=Strict` cookie that no script can read (decision 0058): after a reload, or when the 15-minute token ends, the page trades it for a new one. Signing out deletes it on the server.
- **Errors show the server's own message and its request id** ("Reference: ..."), so a problem a user reports can be found in the log.
- **The screen answers the click, but never claims more than is true.** Confirm shows "sending" at once and "sent" only when the server has said so; a refusal brings the form back with the amount and the reason. Lists opened before appear at once and are read again behind (decision 0053).
- **The balance is read again** after every movement, on every tab change and when you come back to the window, since money can arrive from someone else.
- **A strict Content-Security-Policy** on the page: scripts, styles and data from this origin only, no inline script, no framing. Only the page and its files (`/`, `/index.html`, `/assets/...`, `/favicon.svg`, GET only) are public; everything else still needs a token.

### Run locally, and start over

`scripts/run-local.sh` starts MySQL in Docker (host port 3307) and the built jar (`npm run build` in `frontend/`, then `mvn package`), with demo deposits on. Then open http://localhost:8080 for the web app, or http://localhost:8080/swagger-ui.html to try the API. It listens on this machine only; set `SERVER_ADDRESS=0.0.0.0` to reach it from another device on a network you trust.

`scripts/reset-local-data.sh` empties the local database and keeps the schema, for a clean slate. It deletes every user, wallet, transaction, ledger entry, audit row and lockout counter, keeps the seeded system user and system wallet, and puts the system wallet's balance back to 0 so the books balance on an empty ledger. It also creates three people (`asha`, `kabir` and `meera` at `demo.example`) for a guest account to send money to. It runs as the owner account (the application account cannot delete ledger or audit rows, decision 0031), only against the Compose `mysql` service, and runs as one transaction. Restart the app afterwards to clear its in-memory rate-limit counters.

```bash
scripts/reset-local-data.sh --dry-run   # show the row counts, change nothing
scripts/reset-local-data.sh             # asks you to type "reset"
scripts/reset-local-data.sh --yes       # no question (for scripts)
```

## API

All paths start with `/api/v1`. Every error has the same JSON shape: `code`, `message`, `details`, `timestamp`, `path`, `requestId`. Every response carries an `X-Request-Id` header, the same value that is in every log line of that request (send your own plain id, up to 64 letters, digits, `.`, `_` or `-`, to trace a request across systems; quote it when reporting a problem).

| Method and path | What it does | Access |
|---|---|---|
| `POST /auth/register` | Create a user and their wallet | Public |
| `POST /auth/login` | Return a 15-minute access token, and set the refresh cookie | Public |
| `POST /auth/refresh` | Trade the refresh cookie for a new access token and a new cookie; 204 when there is no cookie | Refresh cookie |
| `POST /auth/logout` | End this browser's sign-in | Refresh cookie |
| `GET /wallet` | Current balance | User |
| `GET /wallet/summary` | Money in and money out over the last 30 days, from the ledger (refused movements do not count), the monthly limit and how much was spent this month | User |
| `GET /wallet/spending` | Where that money out went: the four biggest receivers (withdrawals count as one), and the rest as one amount. Also money in and out for each day |
| `PUT /wallet/spending-limit`, `DELETE /wallet/spending-limit` | Set or remove your own monthly limit. It warns and never stops a payment (decision 0057) | User | User |
| `GET /wallet/statement` | Ledger entries with the running balance, newest first, continued with a `cursor`; one month with `month=2026-12` (India time) | User |
| `POST /wallet/deposit` | Add money (simulated top-up; **only when demo deposits are enabled**, otherwise 404) | User |
| `POST /wallet/withdraw` | Take money out | User |
| `POST /transfers` | Send money to another user by email | User |
| `GET /transactions` | Own history, newest first, continued with a `cursor`; filter by `type`, `status`, `from`, `to`; search with `q` (the other person's email, the note, or an exact amount) | User |
| `GET /transactions/{id}` | One transaction, only if you are a party to it | User |
| `GET /admin/users`, `/admin/transactions`, `/admin/audit-logs` | Read-only views (these keep `page` and `size`) | Admin |
| `PUT /admin/users/{id}/status` | Set a user to ACTIVE, LOCKED or DISABLED (audited; not yourself, admins or the system user) | Admin |
| `POST /admin/login-lockouts/clear` | End the login lockout for an email (audited) | Admin |
| `GET /actuator/health` | Health check | Public |
| `GET /actuator/prometheus`, `/actuator/metrics` | Metrics for monitoring | Admin |

**Amounts are JSON strings**, such as `"30.00"`, in every response (and the recommended form in requests, though a number is still accepted). A JSON number is a 64-bit float in JavaScript, which cannot hold a 15-digit balance exactly (decision 0031). Parse them with a decimal type, never a float.

Deposit, withdraw and transfer need an `Idempotency-Key` header. Status codes: 200 completed, 201 created user, 400 invalid input (including a JSON body that repeats a key or has anything after the object), 401 missing or bad token, 403 wrong role, 404 not found, 406 an Accept header that excludes JSON (checked before any money moves), 409 duplicate email or a reused key with a different request, 413 body over 16 KB, 422 business rejection (such as insufficient balance), 429 too many requests or login attempts (see below; the `Retry-After` header says how many seconds to wait), 503 retry (the database was busy; nothing was stored).

### Pagination: cursors (decision 0033)

The statement and the history are read newest first and continued with a cursor, not page numbers. Ask for the first page with just `size` (default 20, at most 100). Each response is `{"content": [...], "size": 20, "nextCursor": "..."}`; pass `nextCursor` back as `?cursor=...` for the next page, and stop when it is `null`. A cursor makes every page cost the same however far you have read, and a new entry arriving while you read can never make a row repeat or disappear. There is no total count. **`page` is refused on these two lists** (400, "use cursor"); the admin lists still use `page`. A cursor is an opaque string: do not build or edit one.

### Rate limits and login lockout (decision 0032, 0033)

| What | Default | Counted per | Answer |
|---|---|---|---|
| Wrong or right, the 6th login attempt for one email in 15 minutes, and every attempt for the next 15 minutes (even with the right password) | 5 attempts, 15 min window, 15 min lock | email (stored in the database, shared by all instances) | 429 `TOO_MANY_LOGIN_ATTEMPTS` |
| `POST /auth/login` | 20 per minute (burst of 20, then one every 3 s) | client IP address | 429 `TOO_MANY_REQUESTS` |
| `POST /auth/register` | 10 per hour | client IP address | 429 `TOO_MANY_REQUESTS` |
| `POST /auth/refresh`, `/auth/logout` | 120 per minute | client IP address | 429 `TOO_MANY_REQUESTS` |
| Every authenticated request | 120 per minute | user | 429 `TOO_MANY_REQUESTS` |
| Transfer, withdraw, deposit | 30 per minute, in addition | user | 429 `TOO_MANY_REQUESTS` |

The request limits are a **token bucket** by default (`fincore.rate-limit.algorithm`: `token-bucket` or `fixed-window`). Every answer from a limited path carries `RateLimit-Limit` (the burst size), `RateLimit-Remaining` and `RateLimit-Reset` (seconds until the full allowance is back), so a client can slow down before it is refused; a refusal also carries `Retry-After`, and a client should wait that long and not retry in a tight loop. Change the numbers under `fincore.rate-limit` and `fincore.login-lockout` in `application.yml`. An IPv6 client is counted by its /64 network. The request limits are counted in memory by each instance; the lockout is in the database. The client address is the TCP peer address, never a forwarded header (a client could forge one), so **behind a reverse proxy set `server.forward-headers-strategy=native`**, otherwise every client shares the proxy's allowance. Tomcat then believes the header only from a private address; set `server.tomcat.remoteip.internal-proxies` if your proxy has another one, and check that the proxy replaces or extends the header ([hosting guide](docs/hosting.md#visitor-addresses)).

**A path with a percent-encoded character is refused with 400** (decision 0040). Every limit matches the decoded path Spring routes on, and no FinCore path needs encoding, so `/api/v1/%74ransfers` cannot reach the transfer endpoint while skipping its limit, as it once could. Query strings may be encoded as usual.

## How money stays correct

```
request → security filter (JWT) → controller → MovementService      (no transaction: lookups, idempotency)
                                                     │
                                                     ▼
                                          MovementExecutor          (ONE database transaction)
                                   lock both wallets, lower id first
                                   → insert transaction row → check balance
                                   → debit + credit + two ledger entries + audit row → commit
```

- **The ledger is the truth.** Every movement is a DEBIT and a CREDIT, never a single mutable number. A wallet's `balance` column is a cached copy, changed only in the same transaction that writes the matching ledger entry, while holding the wallet's row lock. Deposits and withdrawals use a system wallet as the other side, so the whole ledger always sums to zero and one code path handles everything.
- **Locks come first, in id order.** Inserting the transaction row first makes MySQL take shared foreign-key locks on both wallets, and two concurrent movements then deadlock. Locking the lower wallet id first makes A to B and B to A queue instead of deadlock. The balance is checked under the lock.
- **Retries are safe.** The client sends an `Idempotency-Key`. A unique index on `(user, key)` settles duplicates atomically, even for two identical requests at the same instant. A replay returns a byte-identical reply. The same key with a different request is a 409.
- **Two kinds of failure.** A business rejection (insufficient balance) is stored as a `FAILED` transaction with no ledger entries, and replaying the key returns the same rejection. A technical error rolls everything back, stores nothing, and the same key is safe to retry.
- **Three layers of protection.** Service rules, then database constraints (balance never negative, one debit and one credit per transaction, unique keys), then a **nightly reconciliation job** that re-checks the books and reports anything the first two missed.

### Alerting on the nightly check (decision 0045)
The job publishes three numbers at `/actuator/prometheus` (admin only). Example Prometheus alert rules:

```yaml
- alert: FinCoreBooksDoNotBalance
  expr: fincore_reconciliation_mismatched_checks > 0
  labels: {severity: page}
- alert: FinCoreReconciliationDidNotRun
  expr: time() - fincore_reconciliation_last_run_epoch_seconds > 26 * 3600
  labels: {severity: page}
- alert: FinCoreReconciliationFailed
  expr: increase(fincore_reconciliation_runs_total{outcome="error"}[1d]) > 0
  labels: {severity: page}
```

Nothing sends these by itself: you need a Prometheus and an alert route. The gauges are set when a run finishes, so right after a restart they are empty until the next run.

### The reconciliation job

Every night at 02:00 UTC it runs five read-only checks: **R1** every wallet balance equals its newest ledger entry; **R2** it also equals credits minus debits; **R3** the whole ledger sums to zero; **R4** a completed transaction has exactly two entries and any other has none; **R5** entries sit on the right wallets with the right amount. A mismatch is logged as an ERROR with the offending ids and written to the audit log. **It never repairs anything**: a mismatch means a bug, and the fix is a code change and a reviewed correcting transaction. A MySQL advisory lock makes it safe if several instances run.

## Evidence

The tests are the product. What they prove, and how the important ones were checked:

| Claim | Test | Checked how |
|---|---|---|
| No overdraw under a concurrent drain: 30 transfers of 10 against a balance of 100 give exactly 10 successes and 20 clean 422 rejections, never a 500 or 503 | `TransferConcurrencyIT` | Repeated 5 times; all requests start together behind a latch |
| No deadlock for opposite transfers (A to B and B to A) or a three-wallet cycle | `TransferConcurrencyIT` | **Mutation:** locking the sender first instead of the lower id made 10 of the 25 runs fail |
| Parallel deposits and withdrawals never lose or invent money | `DepositWithdrawConcurrencyIT` | **Mutation:** removing the row lock made all 9 runs fail |
| The same key sent in parallel moves money once, and every caller gets the same reply | `TransferConcurrencyIT`, `DepositWithdrawIT` | Identical bodies compared byte for byte |
| A failure in the middle of a transfer leaves no trace | `TransferRollbackIT`, `TransferRollbackAfterLedgerIT` | A spy really writes the debit (or both entries) before failing, and the rollback must remove them |
| A user cannot see another user's transactions; a stranger gets the same 404 as for a missing id | `HistoryVisibilityIT` | **Mutation:** dropping either half of the ownership rule made 3 tests fail each time |
| History and the 30-day totals are read straight from an index, and paging returns exactly the rows of the rule, in order (decision 0053) | `HistoryIndexIT` | MySQL `EXPLAIN` on 30,000 rows: the right index, no sort; one wallet's whole history paged through equals the plain query |
| No list asks the database once per row (N+1) | `QueriesPerPageIT` | SQL statements counted for one row and for six, on all five lists; **mutation:** reading the emails one by one failed it |
| A user locked while a movement is in flight cannot finish it | `StatusUnderLockIT` | Database locks hold the movement at an exact point; **mutation:** each status check removed in turn made 2 and 1 tests fail |
| Deposits and withdrawals of users on different system wallet shards do not wait for each other, and retries survive adding shards | `SystemWalletShardingIT`, `SystemWalletsTest`, `MovementServiceTest` | A held lock on one shard leaves another shard's user unaffected and its own user waiting; **mutation:** one shard for everyone failed 3 unit and 5 integration tests; hashing with the booked shard turned a retry into a 409 (decision 0034) |
| An encoded path cannot skip a rate limit | `EncodedPathIT`, `RateLimitPathsTest` | Over real HTTP, `/api/v1/%74ransfers`, `/auth/%6cogin` and `/auth/%72egister` are refused and move nothing; every limit matches the decoded path; **mutation:** letting encoded paths through failed 3 integration tests, matching the raw path again failed all 4 unit tests (decision 0040) |
| A crash outside a controller reaches the client as a 500 with its request id, never as a false 401 | `CrashResponseIT` | Reproduces the Java 21 clock failure on demand over real HTTP; before the fix the same tests got 401 three times; a direct request for `/error` still needs a token (decision 0037) |
| Cursor paging never skips or repeats a row, even with the same timestamp or a new row arriving | `CursorPaginationIT`, `WalletIT` | Seven transactions with one timestamp paged one, two and 100 at a time |
| Every request has an id that is in the header, the error body and the log | `RequestIdIT`, `RequestIdFilterTest` | A forged id with a line break is replaced; the log context is cleaned after each request |
| Metrics are readable only by admins and carry no email or amount | `MetricsIT` | Anonymous 401, user 403, admin 200; the scrape text is searched for the test email and amount |
| Each way of corrupting the books is caught by the checks the design names | `ReconciliationIT` | Real movements, then raw SQL breaks the data one way at a time |
| Every database constraint rejects bad data by name | `MigrationIT` | Direct inserts that the application would never make |
| Bad input is a 4xx that stores nothing and logs no error: repeated JSON keys, huge page numbers, odd bodies, headers, filters and URLs | `BadInputIT`, `RawHttpIT` (a raw socket against the embedded Tomcat) | Each fix was removed in turn and the matching test failed (500, or money moved) |
| After every money test, the five ledger invariants hold | `assertBooksBalance()` | Called at the end of every money test |

## Load test

A dependency-free Java program, run by hand against a running instance. It checks money conservation as well as speed: half the transfers are sent twice with the same key and the second reply must be identical, and at the end the sum of every balance must equal exactly what was put in.

```bash
docker compose up -d --build
# the load test deposits money and sends far more requests than the rate limits allow, so put these two lines in .env
# first: FINCORE_DEMO_DEPOSITS_ENABLED=true and SPRING_PROFILES_ACTIVE=loadtest (lifts the limits; never use it for real)
java loadtest/LoadTest.java          # USERS, CONCURRENCY, SECONDS, WARMUP_SECONDS, BASE_URL, SCENARIOS to change it
```

**Measure on mains power, with Low Power Mode off, and with the app inside Docker.** On battery with Low Power Mode the same build ran 12 times slower, and an app on the host reaches MySQL through Docker Desktop's port forwarding, which cut transfers about 2.5 times (decision 0035). Check with `pmset -g | grep lowpowermode` before a run.

**Current result (2026-12-04, decision 0035).** The current code in Docker with MySQL 8 in a second container, on a MacBook (Apple M2, 8 cores, Docker Desktop with 8 CPUs and 8 GB), on mains power. 50 users, 32 concurrent clients, 20 s per scenario after a 5 s warm-up. The load generator ran on the same machine, alongside everything else on the laptop.

| Scenario | Requests | Req/s | p50 ms | p95 ms | p99 ms | max ms | Status codes |
|---|---:|---:|---:|---:|---:|---:|---|
| transfer | 16,949 | 846 | 25.5 | 55.9 | 80.7 | 154 | all 200 |
| transfer (same key sent again) | 8,476 | 423 | 15.9 | 40.1 | 58.6 | 97 | all 200 |
| deposit | 23,858 | 1,192 | 24.3 | 50.9 | 69.6 | 183 | all 200 |
| GET /wallet | 31,115 | 1,555 | 7.4 | 17.6 | 27.6 | 106 | all 200 |
| GET /transactions (size 20) | 31,115 | 1,555 | 10.8 | 23.3 | 37.0 | 125 | all 200 |
| mixed: transfer | 15,386 | 768 | 26.4 | 56.8 | 109.9 | 376 | all 200 |
| mixed: deposit | 4,970 | 248 | 22.5 | 49.8 | 92.1 | 319 | all 200 |
| mixed: GET /wallet | 5,070 | 253 | 6.9 | 20.2 | 37.3 | 275 | all 200 |

- **Correctness held.** Money check: expected 528,828.00, found 528,828.00, **PASS**. All 8,476 repeated-key replies were identical to the first. Every request returned 200, and the app logged no errors.
- **Old code against new, the same day and machine.** The image built on 2026-11-24 (before decisions 0031 to 0035) was run beside the current jar, each against a fresh MySQL, in four configurations:

  | Requests per second | Old, in Docker | New, in Docker | Old, app on host | New, app on host |
  |---|---:|---:|---:|---:|
  | transfer | 871 | 846 | 346 | 341 |
  | deposit | 427 | **1,192** | 241 | 511 |
  | GET /wallet and history | 1,060 | **1,555** | 839 | 844 |

  The features added since cost transfers nothing measurable (871 against 846 is within run-to-run noise). Deposits are 2.8 times faster in Docker because the system wallet is sharded (decision 0034). The host columns show the cost of reaching MySQL through Docker Desktop's port forwarding.
- **This run found a production bug** (decision 0035): in the Docker image, which runs Java 21, every login and register failed until the clock was fixed. The tests ran on Java 25, where the JDK bug behind it is fixed.
- **These numbers describe this laptop and these settings only.** They are not a promise about any other machine, a different database size, or production traffic. There was one run per configuration, so treat small differences as noise.

**First run (2026-11-24).** 293 transfers, 257 deposits and 579 reads a second, all 200, money check PASS, with the same image that did 871 transfers above, so that run was almost certainly throttled too (the power state was not recorded). What it showed about correctness still stands:
- **Reconciliation on the data afterwards:** 20,509 transactions, 41,018 ledger entries, all five checks clean. It also ran 12 times, every 5 seconds, **during** a second load run: all clean, no audit rows, no errors.
- **Reconciliation has a cost.** With the job running every 5 seconds, which is far more often than nightly, transfer throughput fell by more than half in that shorter run, because R2 and R4 scan whole tables. Nightly is fine at this size. At real volume the job should check only rows changed since the last run.

**System wallet shards, measured (decision 0034, 2026-12-04).** Same build, same machine, one variable: the number of system wallet shards. I removed shards 1 to 15 from the local database to get the old single wallet back (the code then read the shard list on every call), then restored them. For each setting the app was restarted cold and three 20-second deposits-only rounds were run (`SCENARIOS=deposit`, 50 users, 32 clients, 5 s deposit warm-up). MySQL's `Innodb_row_lock_waits` was read before and after each round. This was measured before decision 0035 found the power problem: the laptop was on battery with Low Power Mode on, and the app ran on the host. The ratios hold, because both settings ran under the same conditions; the absolute numbers do not (see the table above for those).

| System wallet | Round | Deposits/s | p50 ms | p95 ms | p99 ms | Row-lock waits | Status codes | Money check |
|---|---:|---:|---:|---:|---:|---:|---|---|
| 1 row (as before) | 1 | 60 | 502.2 | 801.2 | 946.5 | 213,961 | all 200 | PASS |
| 1 row (as before) | 2 | 59 | 472.5 | 1,006.8 | 1,175.3 | 216,250 | all 200 | PASS |
| 1 row (as before) | 3 | 82 | 337.0 | 746.7 | 1,181.4 | 217,677 | all 200 | PASS |
| 16 shards | 1 | 138 | 207.4 | 426.4 | 554.1 | 25,249 | all 200 | PASS |
| 16 shards | 2 | 164 | 169.2 | 374.1 | 677.2 | 25,534 | all 200 | PASS |
| 16 shards | 3 | 221 | 138.0 | 217.4 | 275.7 | 25,914 | all 200 | PASS |

- **Deposits ran 2.3 to 2.8 times faster, round for round, and the median wait fell by the same factor.** Row-lock waits fell about 8.5 times, from about 130 to 180 per deposit to 6 to 9. What remains is mostly users colliding on their own wallets (50 users, 32 clients) and a busy CPU, not the system wallet. Both settings got faster from round to round as the JVM warmed up, which is why the comparison is round for round.
- **Correctness held in every round:** all 200, money check PASS. The five reconciliation checks were also run on the data after a full four-scenario run with each setting: all clean, and with 16 shards the money was spread over all 16.

## Project layout

```
com.sparsh.fincore
├── config     security, JWT, OpenAPI, clock, scheduling, request id, size limit and rate-limit filters
├── ratelimit  the RateLimiter interface, token bucket and fixed window
├── auth       register, login, token
├── user       user entity
├── wallet     wallet entity, balance and statement
├── transfer   all money movement, history, idempotency
├── ledger     ledger entries, the five checks, the reconciliation job
├── audit      append-only audit trail
├── admin      admin views, and two audited operator actions
└── common     error model, handler, cursor, money formatting, metrics, current-user helper
frontend/                         the web app: React + TypeScript + Vite (src/api.ts is the one API client)
src/main/resources/db/migration   V1 to V11: the schema, versioned (Hibernate only validates it)
docs/decisions.md                 every design decision, its reason, and the accepted gaps
docs/hosting.md                   how to run it as a public demo: services, settings, checks, cost
docs/capacity.md                  the capacity estimate: requests a second, storage a year, what breaks first
loadtest/LoadTest.java            the load test
scripts/init-env.sh               creates .env with random secrets
scripts/run-local.sh              starts local MySQL (Docker) and the jar
scripts/reset-local-data.sh       empties the local database, keeps the schema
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
| `FINCORE_DB_CA` | The database's CA certificate as PEM text, for a connection with `sslMode=VERIFY_CA` ([hosting guide](docs/hosting.md)). Unset locally |
| `PORT` | The port the app listens on (default 8080) |
| `FINCORE_RECONCILIATION_CRON` | Schedule of the reconciliation job (default `0 0 2 * * *`, UTC) |

The database, the JVM and the JDBC connection all run in UTC.

## What is and is not verified

**Verified by running it:** all 446 backend tests and 71 web app tests; the full Docker Compose stack before decision 0045 (the app turned healthy in about 15 seconds, ran the migrations, ran as a non-root user, and a register, login, deposit, transfer and replay worked over real HTTP); on 2026-12-24 the multi-stage image build and the whole Compose stack with its `migrate` service on an empty database (register, login, deposits up to the wallet limit, a refusal, a transfer and a withdrawal over real HTTP); the load test and the reconciliation checks on its data; and on 2026-12-04 the jar under full load inside the runtime image (Java 21), after the clock fix of decision 0035. After the move to MySQL 8.4 the Compose stack was started again on an empty database (register, login, deposit, withdraw).

**Not verified:**
- **There is no automated dependency scan.** A manual lookup on 2027-01-02 (osv.dev) found advisories in 7 Java libraries (Spring Boot 3.5, Spring Framework 6.2, Spring Security 6.5 and commons-lang3) and none in the npm packages. None is judged to apply: they concern request matchers, form binding, XSLT views and event streams that this code does not use. But the 3.5 line gets no more free fixes, so moving to Spring Boot 4 is the next step before anything more serious than a demo.
- **Tests ran on Java 25 until decision 0038**, which hid a real bug (decision 0035: the clock failed on Java 21 only, so login was broken in the image while every test passed). Now the pom refuses to build on anything but Java 21, the version of the image and CI, and the whole suite passes on it.

## Known limits (accepted for v1, on purpose)

An access token cannot be revoked: signing out ends the refresh token at once, but a stolen access token works until it expires (15 minutes). Rate limits are per instance (the lockout is shared), and anyone can lock someone else's email for 15 minutes by guessing wrongly (decision 0032). One database, so it is a single point of failure. Deposit is a simulated top-up that is off by default (decision 0031). One currency (INR). Swagger is public (turn it off for a real deployment). The full list, with reasons, is in [docs/decisions.md](docs/decisions.md).

## After v1

Two small follow-ups, each about a week: a **Redis** cache for balance reads (the ledger and the wallet row stay the source of truth), and **Kafka with an outbox** so events are never lost and never sent for a transfer that rolled back.
