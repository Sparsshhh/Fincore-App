# Hosting the public demo

How FinCore runs as a public **demo** (decision 0061). It is not a real wallet: the money is made up, and every account is deleted each night. The steps are for [Railway](https://railway.com), in one project, region Singapore. Nothing in the code depends on Railway.

## The four services

| Service | Built from | Runs | Public address |
|---|---|---|---|
| `mysql` | `docker/mysql/Dockerfile`, root directory `/docker/mysql` | always, with a volume on `/var/lib/mysql` | **none** |
| `migrate` | `Dockerfile` | once per release, then exits | none |
| `app` | `Dockerfile` | always, **exactly 1 replica**, serverless off | yes |
| `reset` | `docker/mysql/Dockerfile`, root directory `/docker/mysql` | as a cron job, every night | none |

Only `app` gets a public address. The owner password is in `mysql`, `migrate` and `reset`, **never in `app`**. So do not use Railway's pre-deploy command for the migration: it runs with the settings of the service it belongs to.

Automatic deploys are off for all four. Railway cannot make one service wait for another, so a release is done by hand: `migrate` first, then `app`. If a release changes the tables and `migrate` was forgotten, `app` refuses to start, because Hibernate checks the schema.

## Settings

Make each secret yourself and paste it into Railway as a **sealed** variable. Use new values, not the ones in your `.env`. Run this once per value, and do not save the output anywhere else:

```bash
openssl rand -hex 32
```

**`mysql`**: `MYSQL_DATABASE=fincore`, `FINCORE_MIGRATION_USER=fincore_owner`, `FINCORE_DB_USER=fincore_app`, `TZ=UTC`, and the secrets `MYSQL_ROOT_PASSWORD`, `FINCORE_MIGRATION_PASSWORD`, `FINCORE_DB_PASSWORD`. Memory limit 512 MB. Start command (one line; the options keep it small, and `require-secure-transport` refuses an unencrypted connection):

```
docker-entrypoint.sh mysqld --default-time-zone=+00:00 --character-set-server=utf8mb4 --performance-schema=OFF --innodb-buffer-pool-size=64M --disable-log-bin --max-connections=30 --require-secure-transport=ON
```

**The certificate.** MySQL makes its own certificate authority on the first start. Copy the text of `/var/lib/mysql/ca.pem` from the `mysql` container into `FINCORE_DB_CA` of the other three services. It is public, not a secret. (`ca-key.pem` beside it **is** a secret: leave it there.) The app then accepts only the server that holds a certificate from this authority. The name in the certificate is not checked, because MySQL does not put one in; this authority signed nothing but this server.

**`migrate`** and **`app`** share these:

| Variable | Value |
|---|---|
| `FINCORE_DB_URL` | `jdbc:mysql://mysql.railway.internal:3306/fincore?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&sslMode=VERIFY_CA&fallbackToSystemTrustStore=false&trustCertificateKeyStoreUrl=file:/tmp/db-ca.p12&trustCertificateKeyStorePassword=changeit` |
| `FINCORE_DB_CA` | the certificate above |
| `FINCORE_DB_USER` | `fincore_app` |
| `FINCORE_DB_PASSWORD` | secret, the same as in `mysql` |
| `JAVA_TOOL_OPTIONS` | `-Xmx256m -XX:+UseSerialGC` |

(`changeit` is not a secret: it opens a file that holds only the public certificate.)

**`migrate`** also: `FINCORE_MIGRATION_USER=fincore_owner`, the secret `FINCORE_MIGRATION_PASSWORD`, and `FINCORE_JWT_SECRET=migrate-only-placeholder-not-a-signing-key-0000`. Start command `/app/start.sh --fincore.migrate-only=true --server.port=0`, restart policy "never".

**`app`** also:

| Variable | Value | Why |
|---|---|---|
| `FINCORE_JWT_SECRET` | secret | signs the access tokens |
| `FINCORE_FLYWAY_ENABLED` | `false` | no migration here, so no owner password either (decision 0045) |
| `FINCORE_DEMO_DEPOSITS_ENABLED` | `true` | demo money; the caps of `application.yml` stay as they are |
| `SERVER_REQUEST_HEADER_FORWARDED_STRATEGY` | `web-server` | see "Visitor addresses" |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | `5` | the database allows 30 connections |
| `FINCORE_RECONCILIATION_CRON` | `0 0 20 * * *` | the books are checked at 20:00 UTC, before the reset |

Memory limit 768 MB (it used 423 MB after 3,200 requests in a test on a laptop; MySQL used 214 MB), health check path `/actuator/health`. `PORT` comes from Railway. **Never set `SPRING_PROFILES_ACTIVE=loadtest`**: it switches the limits off. Leave `FINCORE_SECURE_COOKIE` alone.

**`reset`**: `FINCORE_DB_HOST=mysql.railway.internal`, `FINCORE_DB_CA`, `FINCORE_MIGRATION_USER=fincore_owner`, the secret `FINCORE_MIGRATION_PASSWORD`, and `FINCORE_RESET_DELETES_EVERYTHING=yes`. Start command `reset-demo`, schedule `30 20 * * *` (02:00 in India), restart policy "never". Run it once by hand after the first `migrate`: it also creates the three people a guest can send money to.

## Visitor addresses

Sign-in and sign-up are limited per visitor address. Behind a proxy the address is in the `X-Forwarded-For` header, and a visitor can write that header too. With `web-server`, Tomcat reads it **only** when a private address sent the request, and takes the **last** address in it that is not private, which is the one the proxy added. `ProxyAddressIT` and `UntrustedProxyIT` prove both.

What the code cannot prove is the host's part: the proxy must replace or extend that header. One that passed a visitor's header through untouched would let them pick a new address for every request. Check it on the live site before sharing the link, and again if the host changes its network:

```bash
URL=https://your-address
for i in $(seq 1 25); do curl -s -o /dev/null -w '%{http_code} ' -X POST "$URL/api/v1/auth/login" \
  -H 'Content-Type: application/json' -H "X-Forwarded-For: 203.0.113.$i" -H "X-Real-IP: 203.0.113.$i" -d '{}'; done
```

The last few answers must be `429`. If all are `400`, a header got through: take the site offline. Then ask from a second network (a phone on mobile data) at once: it must **not** get `429`. If it does, all visitors share one allowance, which is safe but too strict.

## What it does not do

- **One copy only.** The request limits are in memory, so a second copy would double them, and a restart clears them. The lockout after wrong passwords is in the database and survives both.
- **A release is a short outage**, and a database release a slightly longer one.
- **Nobody is told when the nightly check fails.** It is in the log of `app` as `RECONCILIATION MISMATCH` or `RECONCILIATION FAILED TO RUN`. After the reset the evidence in the database is gone.
- **No backups.** Everything is deleted each night on purpose.
- **Railway keeps its own logs for 7 days** (Hobby plan), with visitors' addresses in them. The nightly reset does not reach those.

## Cost, and how to switch it off

In the workspace's usage settings, set an email alert at $7 and a hard limit at $10, before the first deploy. At the hard limit Railway stops everything.

- **Pause:** in each service, open the latest deployment's menu and choose **Remove**. The volume stays and still costs a little.
- **Stop for good:** project settings, **Danger**, **Delete Project**. Then check that no volume is left, and cancel the plan.
