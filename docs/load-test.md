# Load test

[Back to the README](../README.md)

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
