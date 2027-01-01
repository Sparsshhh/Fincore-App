# Capacity estimate

The first thing a design needs (HLD step 2) is a rough size: how many requests a second, how much data a year, and
therefore whether one database is enough and what breaks first. **Everything below is an assumption or a rough
order of magnitude, not a measurement of a real deployment.** Change the assumptions and redo the arithmetic; being off by
2x does not change the design, being off by 100x would.

## Assumptions (per day, for 1 million registered users)

| Assumption | Value | Why |
|---|---|---|
| Daily active users (DAU) | 100,000 (10 %) | typical for a wallet people open when they pay |
| Money movements per active user | 3 | transfers, withdrawals and top-ups |
| Reads per active user (balance, statement, history) | 10 | looking, not paying |
| Logins per active user | 2 | an assumption from before the refresh token (decision 0058). Now a sign-in lasts 7 days, so password logins are fewer, and each visit adds a cheap refresh instead |
| Peak against average | 3x | rule of thumb: peak is two to three times the average |
| Seconds in a day | 100,000 | rounded from 86,400, so "per day / 100,000" is requests per second |

## Requests per second

| Traffic | Per day | Average | Peak (x3) | What it costs |
|---|---:|---:|---:|---|
| Money movements | 300,000 | 3 / s | 9 / s | one short database transaction, two row locks |
| Reads | 1,000,000 | 10 / s | 30 / s | one or two indexed queries |
| Logins | 200,000 | 2 / s | 6 / s | one BCrypt hash, about 100 to 250 ms of one CPU core each, **the most expensive request** |

So one application instance is enough for the application tier (6 logins a second is about one core). The tier is
stateless apart from the rate-limit counters (decision 0032), so more instances can simply be added behind a load balancer.

## What one database can do (measured, on a laptop)

The [load test](load-test.md) ran against one MySQL container on a MacBook (Apple M2) sharing its CPUs with the load
generator, on mains power with the app inside Docker (decision 0035): about **850 transfers per second and 1,190
deposits per second** at p99 below 81 ms, and about 1,550 balance and history reads per second. That is roughly 90 times
the peak above for transfers and 50 times for reads. A server will do better than a laptop, but treat the order of
magnitude, not the digits. (Earlier figures of about 290 transfers a second were measured on a throttled laptop.)

**The system wallet was the hot spot.** Every deposit and every withdrawal locked the one system wallet row, so those
movements were serialised (transfers between two users lock only those two wallets). With one row the same machine did
about 430 deposits a second; since decision 0034 the system wallet is 16 shards, each user uses one, and the same test
does about 1,190 (2.8 times). The per-row ceiling now applies to each shard rather than to everyone, so expect the
database primary, not one row, to be the limit.

## Storage

One movement writes a transaction row, two ledger rows and an audit row. A login writes an audit row. Row sizes are
estimates, including indexes.

| Table | Rows per day | About per row | Per day | Per year |
|---|---:|---:|---:|---:|
| transactions | 300,000 | 500 B | 150 MB | 55 GB |
| ledger_entries | 600,000 | 150 B | 90 MB | 33 GB |
| audit_logs (movements and logins) | 500,000 | 250 B | 125 MB | 45 GB |
| **Total** | | | **about 365 MB** | **about 135 GB** |

The audit log grows fastest relative to its usefulness, and it cannot be purged by design, so it is the first table that
needs a retention or partitioning plan. 135 GB a year fits one database for several years; it is the backup, restore and
index size that become uncomfortable first, not the disk.

## What breaks first, and what to do about it

| If traffic grows by | First thing to give | Reach for (HLD cheat sheet) |
|---|---|---|
| 10x (1 million active users) | login CPU: 60 logins a second is about 10 cores, so several app instances; tables near 1.3 TB a year | more stateless instances behind a load balancer; a shared rate-limit store; partition `audit_logs` and `transactions` by time and archive |
| 100x | one primary for reads and writes (the system wallet row was first here; split into 16 shards by decision 0034, about 1,190 deposits a second measured; add shards by migration if one becomes hot) | read replicas for statements and history; a cache for balance display (never for the balance check itself); a queue and the outbox pattern for the audit trail and notifications |
| a single region failing | everything, today | replicas in a second zone, tested backups (state the RPO and RTO first) |

Redo this table when the assumptions change, and measure before building any of it: the load test and the metrics added in
decision 0033 (`http_server_requests` percentiles, Hikari pool saturation, `fincore.movements`) are how.
