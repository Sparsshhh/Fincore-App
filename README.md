# FinCore

[![CI](https://github.com/Sparsshhh/Fincore-App/actions/workflows/ci.yml/badge.svg)](https://github.com/Sparsshhh/Fincore-App/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

A digital wallet that won't pay twice. Open an account, add money, send it to a friend, and read your statement. It runs on demo money, and it exists to prove one claim:

> Money moves correctly under concurrency, client retries and failure.

| Home | Send money |
| --- | --- |
| ![Home: the cards, the balance and the latest payments](docs/screenshots/home.jpg) | ![The sheet for sending money, with an optional note](docs/screenshots/send.jpg) |

Java 21, Spring Boot and MySQL 8.4, with a web app in React and TypeScript. Version 1 is complete. It isn't deployed anywhere, so you run it on your own machine.

## Try it

You only need Docker.

```bash
./scripts/init-env.sh                               # once: creates .env with random secrets
echo 'FINCORE_DEMO_DEPOSITS_ENABLED=true' >> .env   # lets you add demo money; off by default
docker compose up --build
```

Open http://localhost:8080 and create two accounts, so one can pay the other. The API can be tried at http://localhost:8080/swagger-ui/index.html. If port 3306 is taken, or to develop without Docker, see [Running FinCore](docs/running.md).

## Why it doesn't pay twice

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

- **Every payment carries its own key.** Send it again and you get the first answer back. Nothing runs twice.
- **Money is never just a number that changes.** Each movement is written down twice, as a debit and a credit, and the two always sum to zero.
- **Both wallets are locked before the balance is checked,** always in the same order, so payments in opposite directions queue instead of blocking each other.
- **It all happens or none of it does.** One database transaction covers the whole payment.
- **The books are checked every night.** Five checks look for anything the rules above missed. They report a problem and never quietly repair it.

## How I know

446 backend tests (343 of them against a real MySQL), 71 web app tests, and 4 that make payments in a real browser. GitHub runs them all on every push.

| I tried to | What happened |
|---|---|
| Send 30 payments of ₹10 at once from a wallet with ₹100 | Exactly 10 went through, and 20 were refused |
| Press Confirm again and again, or pay again after losing the reply | Paid once |
| Break a transfer halfway | No trace of it was left |
| Pay in both directions at the same moment | No deadlock |
| Remove the lock on purpose | The tests failed, as they should |

In a load test on a laptop it handled 846 transfers a second, and the final balances matched to the paisa. [Every test and how it was checked](docs/testing.md), and [the load test](docs/load-test.md).

## What it doesn't do

It uses one currency and one database, and deposits are simulated. A stolen access token works until it expires, after 15 minutes at most. [The full list](docs/testing.md#known-limits-accepted-for-v1-on-purpose).

## Read more

| | |
|---|---|
| [How it works](docs/how-it-works.md) | Architecture, the ledger, locks, the nightly check, project layout |
| [Running it](docs/running.md) | Docker, local development, starting over, configuration |
| [Hosting it](docs/hosting.md) | Running it as a public demo: services, settings, checks, cost |
| [The web app](docs/web-app.md) | More screenshots, commands, how it handles money and sign-in |
| [API](docs/api.md) | Every endpoint, paging, rate limits |
| [Testing](docs/testing.md) | What each test proves, what isn't verified, known limits |
| [Load test](docs/load-test.md) | Method and results |
| [Capacity](docs/capacity.md) | What would break first as it grows |
| [Decisions](docs/decisions.md) | Every design decision and its reason |

[MIT licence](LICENSE)
