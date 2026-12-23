# The official MySQL image plus the script that creates FinCore's two database accounts on first start
# (decision 0031). Built into the image, not bind-mounted, so it works the same on every machine and Docker setup.
FROM mysql:8.4
COPY --chmod=0755 10-users.sh /docker-entrypoint-initdb.d/10-users.sh
