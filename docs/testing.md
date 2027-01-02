# What the tests prove

[Back to the README](../README.md)

## Evidence

446 backend tests run on Java 21: 103 unit tests and 343 integration tests against a real MySQL 8.4 started by Testcontainers. The web app has 71 tests of its own, and 4 more make payments in a real browser (Playwright).

The tests are the product. What they prove, and how the important ones were checked:

| Claim | Test | Checked how |
|---|---|---|
| In a real browser, pressing Confirm again and again, or paying again after the reply got lost, pays once | `frontend/e2e/payments.spec.ts` | Balances read from the server; **mutation:** a new key for every try failed the lost reply, and dropping the press guard as well failed both |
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
| A visitor behind a proxy has an allowance of their own, and cannot get a new one by writing an `X-Forwarded-For` header | `ProxyAddressIT`, `UntrustedProxyIT` | Over real HTTP; **mutation:** proxy handling off failed 3 tests, trusting any private address failed the other (decision 0061) |
| The nightly clean-up of the demo leaves no visitor data, books that balance, and no half payment even while money is moving | `DemoResetIT` | The real script, as the owner account; **mutation:** not putting the system balance back failed 2 tests (decision 0061) |
| Cursor paging never skips or repeats a row, even with the same timestamp or a new row arriving | `CursorPaginationIT`, `WalletIT` | Seven transactions with one timestamp paged one, two and 100 at a time |
| Every request has an id that is in the header, the error body and the log | `RequestIdIT`, `RequestIdFilterTest` | A forged id with a line break is replaced; the log context is cleaned after each request |
| Metrics are readable only by admins and carry no email or amount | `MetricsIT` | Anonymous 401, user 403, admin 200; the scrape text is searched for the test email and amount |
| Each way of corrupting the books is caught by the checks the design names | `ReconciliationIT` | Real movements, then raw SQL breaks the data one way at a time |
| Every database constraint rejects bad data by name | `MigrationIT` | Direct inserts that the application would never make |
| Bad input is a 4xx that stores nothing and logs no error: repeated JSON keys, huge page numbers, odd bodies, headers, filters and URLs | `BadInputIT`, `RawHttpIT` (a raw socket against the embedded Tomcat) | Each fix was removed in turn and the matching test failed (500, or money moved) |
| After every money test, the five ledger invariants hold | `assertBooksBalance()` | Called at the end of every money test |

## What is and is not verified

**Verified by running it:** all 446 backend tests, 71 web app tests and 4 browser tests; the full Docker Compose stack before decision 0045 (the app turned healthy in about 15 seconds, ran the migrations, ran as a non-root user, and a register, login, deposit, transfer and replay worked over real HTTP); on 2026-12-24 the multi-stage image build and the whole Compose stack with its `migrate` service on an empty database (register, login, deposits up to the wallet limit, a refusal, a transfer and a withdrawal over real HTTP); the load test and the reconciliation checks on its data; and on 2026-12-04 the jar under full load inside the runtime image (Java 21), after the clock fix of decision 0035. After the move to MySQL 8.4 the Compose stack was started again on an empty database (register, login, deposit, withdraw).

**Not verified:**
- **CI has no dependency security scan.** Dependabot opens weekly update pull requests (decision 0044). A manual lookup on 2027-01-02 (osv.dev) found advisories in 7 Java libraries (Spring Boot 3.5, Spring Framework 6.2, Spring Security 6.5 and commons-lang3) and none in the npm packages. None is judged to apply: they concern request matchers, form binding, XSLT views and event streams that this code does not use. But the 3.5 line gets no more free fixes, so moving to Spring Boot 4 is the next step before anything more serious than a demo.
- **Tests ran on Java 25 until decision 0038**, which hid a real bug (decision 0035: the clock failed on Java 21 only, so login was broken in the image while every test passed). Now the pom refuses to build on anything but Java 21, the version of the image and CI, and the whole suite passes on it.

## Known limits (accepted for v1, on purpose)

An access token cannot be revoked: signing out ends the refresh token at once, but a stolen access token works until it expires (15 minutes). Rate limits are per instance (the lockout is shared), and anyone can lock someone else's email for 15 minutes by guessing wrongly (decision 0032). One database, so it is a single point of failure. Deposit is a simulated top-up that is off by default (decision 0031). One currency (INR). Swagger is public (turn it off for a real deployment). The full list, with reasons, is in [decisions.md](decisions.md).

## After v1

Two small follow-ups, each about a week: a **Redis** cache for balance reads (the ledger and the wallet row stay the source of truth), and **Kafka with an outbox** so events are never lost and never sent for a transfer that rolled back.
