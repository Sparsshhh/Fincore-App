#!/usr/bin/env bash
# Creates .env with random secrets, once. Never overwrites an existing .env.
# The secrets are generated on your machine and the file is git-ignored.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -f .env ]; then
  echo ".env already exists, leaving it alone."
  exit 0
fi

command -v openssl >/dev/null || { echo "openssl is needed to generate the secrets" >&2; exit 1; }

umask 077   # the file is readable by you only
cat > .env <<EOF
FINCORE_MIGRATION_USER=fincore_owner
FINCORE_MIGRATION_PASSWORD=$(openssl rand -hex 16)
FINCORE_DB_USER=fincore_app
FINCORE_DB_PASSWORD=$(openssl rand -hex 16)
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 16)
FINCORE_JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')
FINCORE_DEMO_DEPOSITS_ENABLED=false
EOF
echo "Created .env with random secrets (it is git-ignored)."
