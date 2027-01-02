# API

[Back to the README](../README.md)

All paths start with `/api/v1`. Every error has the same JSON shape: `code`, `message`, `details`, `timestamp`, `path`, `requestId`. Every response carries an `X-Request-Id` header, the same value that is in every log line of that request (send your own plain id, up to 64 letters, digits, `.`, `_` or `-`, to trace a request across systems; quote it when reporting a problem).

| Method and path | What it does | Access |
|---|---|---|
| `POST /auth/register` | Create a user and their wallet | Public |
| `POST /auth/login` | Return a 15-minute access token, and set the refresh cookie | Public |
| `POST /auth/refresh` | Trade the refresh cookie for a new access token and a new cookie; 204 when there is no cookie | Refresh cookie |
| `POST /auth/logout` | End this browser's sign-in | Refresh cookie |
| `GET /wallet` | Current balance | User |
| `GET /wallet/summary` | Money in and money out over the last 30 days, from the ledger (refused movements do not count), the monthly limit and how much was spent this month | User |
| `GET /wallet/spending` | Where that money out went: the four biggest receivers (withdrawals count as one), and the rest as one amount. Also money in and out for each day | User |
| `PUT /wallet/spending-limit`, `DELETE /wallet/spending-limit` | Set or remove your own monthly limit. It warns and never stops a payment (decision 0057) | User |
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

## Pagination: cursors (decision 0033)

The statement and the history are read newest first and continued with a cursor, not page numbers. Ask for the first page with just `size` (default 20, at most 100). Each response is `{"content": [...], "size": 20, "nextCursor": "..."}`; pass `nextCursor` back as `?cursor=...` for the next page, and stop when it is `null`. A cursor makes every page cost the same however far you have read, and a new entry arriving while you read can never make a row repeat or disappear. There is no total count. **`page` is refused on these two lists** (400, "use cursor"); the admin lists still use `page`. A cursor is an opaque string: do not build or edit one.

## Rate limits and login lockout (decision 0032, 0033)

| What | Default | Counted per | Answer |
|---|---|---|---|
| Wrong or right, the 6th login attempt for one email in 15 minutes, and every attempt for the next 15 minutes (even with the right password) | 5 attempts, 15 min window, 15 min lock | email (stored in the database, shared by all instances) | 429 `TOO_MANY_LOGIN_ATTEMPTS` |
| `POST /auth/login` | 20 per minute (burst of 20, then one every 3 s) | client IP address | 429 `TOO_MANY_REQUESTS` |
| `POST /auth/register` | 10 per hour | client IP address | 429 `TOO_MANY_REQUESTS` |
| `POST /auth/refresh`, `/auth/logout` | 120 per minute | client IP address | 429 `TOO_MANY_REQUESTS` |
| Every authenticated request | 120 per minute | user | 429 `TOO_MANY_REQUESTS` |
| Transfer, withdraw, deposit | 30 per minute, in addition | user | 429 `TOO_MANY_REQUESTS` |

The request limits are a **token bucket** by default (`fincore.rate-limit.algorithm`: `token-bucket` or `fixed-window`). Every answer from a limited path carries `RateLimit-Limit` (the burst size), `RateLimit-Remaining` and `RateLimit-Reset` (seconds until the full allowance is back), so a client can slow down before it is refused; a refusal also carries `Retry-After`, and a client should wait that long and not retry in a tight loop. Change the numbers under `fincore.rate-limit` and `fincore.login-lockout` in `application.yml`. An IPv6 client is counted by its /64 network. The request limits are counted in memory by each instance; the lockout is in the database. The client address is the TCP peer address, never a forwarded header (a client could forge one), so **behind a reverse proxy set `server.request.header.forwarded.strategy=web-server`**, otherwise every client shares the proxy's allowance. Tomcat then believes the header only from a private address; set `server.tomcat.remoteip.internal-proxies` if your proxy has another one, and check that the proxy replaces or extends the header ([hosting guide](hosting.md#visitor-addresses)).

**A path with a percent-encoded character is refused with 400** (decision 0040). Every limit matches the decoded path Spring routes on, and no FinCore path needs encoding, so `/api/v1/%74ransfers` cannot reach the transfer endpoint while skipping its limit, as it once could. Query strings may be encoded as usual.
