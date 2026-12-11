#!/usr/bin/env bash
# Refresh secret values in /opt/pj/.env from Secrets Manager.
# .env is root-only (0600). Values are never printed.
set -euo pipefail
cd /opt/pj
# shellcheck disable=SC1091
set -a; . ./.env; set +a

db_json="$(aws secretsmanager get-secret-value --secret-id "$DB_SECRET_ARN" \
  --query SecretString --output text)"
db_password="$(printf '%s' "$db_json" | python3 -c 'import json,sys; print(json.load(sys.stdin)["password"])')"
jwt_secret="$(aws secretsmanager get-secret-value --secret-id "$JWT_SECRET_ARN" \
  --query SecretString --output text)"

python3 - "$db_password" "$jwt_secret" <<'PY'
import pathlib, shlex, sys
path = pathlib.Path(".env")
lines = path.read_text().splitlines()
updates = {"DB_PASSWORD": shlex.quote(sys.argv[1]), "JWT_SECRET": shlex.quote(sys.argv[2])}
out = []
for line in lines:
    key = line.split("=", 1)[0] if "=" in line else ""
    out.append(f"{key}={updates.pop(key)}" if key in updates else line)
out.extend(f"{k}={v}" for k, v in updates.items())
path.write_text("\n".join(out) + "\n")
PY
chmod 600 .env
