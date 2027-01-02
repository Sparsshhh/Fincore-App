# The official MySQL image plus the script that creates FinCore's two database accounts on first start
# (decision 0031). Built into the image, not bind-mounted, so it works the same on every machine and Docker setup.
FROM mysql:8.4
COPY --chmod=0755 10-users.sh /docker-entrypoint-initdb.d/10-users.sh
# The nightly clean-up of the public demo (decision 0061). Nothing runs it here: it is the start command of a separate job.
COPY --chmod=0755 reset-demo.sh /usr/local/bin/reset-demo
COPY reset.sql /usr/local/share/fincore/reset.sql
