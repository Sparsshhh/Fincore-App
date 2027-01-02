# How FinCore works

[Back to the README](../README.md)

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

The two ledger entries always sum to zero, and the nightly reconciliation job checks that across the whole ledger. Details are in [How money stays correct](#how-money-stays-correct), below.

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
docs/capacity.md                  the capacity estimate: requests a second, storage a year, what breaks first
loadtest/LoadTest.java            the load test
docs/hosting.md                   running it as a public demo
scripts/init-env.sh               creates .env with random secrets
scripts/run-local.sh              starts local MySQL (Docker) and the jar
scripts/reset-local-data.sh       empties the local database, keeps the schema
```
