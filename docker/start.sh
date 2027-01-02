#!/bin/bash
# Starts FinCore. If FINCORE_DB_CA holds the database's CA certificate (PEM text, public), it is put in the store file the
# JDBC driver reads, so sslMode=VERIFY_CA can check the server (decision 0061). Without it nothing changes.
set -euo pipefail
if [[ -n "${FINCORE_DB_CA:-}" ]]; then
  rm -f /tmp/db-ca.p12
  # keytool insists on a password; it protects nothing here, because a CA certificate is not a secret.
  printf '%s\n' "$FINCORE_DB_CA" | keytool -importcert -noprompt -alias db -keystore /tmp/db-ca.p12 -storetype PKCS12 -storepass changeit
fi
# Size the heap from the container's memory limit; exec, so SIGTERM reaches Java (graceful shutdown is on).
exec java -XX:MaxRAMPercentage=75 -Duser.timezone=UTC -jar /app/fincore.jar "$@"
