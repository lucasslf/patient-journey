#!/usr/bin/env bash
# Behavioral tests for V16: forced password change flag (M24).
set -euo pipefail
: "${DATABASE_URL:?Defina DATABASE_URL}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"
echo "== aplica migração V16 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V16__must_change_password.sql
$PSQL -c "INSERT INTO users (email, senha_hash, papel) VALUES ('default16@teste.br', 'hash', 'PACIENTE');"
$PSQL -c "INSERT INTO users (email, senha_hash, papel, must_change_password) VALUES ('seeded16@teste.br', 'hash', 'MEDICO', TRUE);"
default_value="$($PSQL -t -A -c "SELECT must_change_password FROM users WHERE email='default16@teste.br';")"
seeded_value="$($PSQL -t -A -c "SELECT must_change_password FROM users WHERE email='seeded16@teste.br';")"
[ "$default_value" = "f" ] || { echo "FALHOU: default deveria ser false ($default_value)"; exit 1; }
[ "$seeded_value" = "t" ] || { echo "FALHOU: seeded deveria ser true ($seeded_value)"; exit 1; }
if psql "$DATABASE_URL" -q -c "UPDATE users SET must_change_password = NULL WHERE email='seeded16@teste.br';" 2>/dev/null; then
  echo "FALHOU: NULL deveria ser rejeitado"; exit 1
fi
echo "ok: V16 must_change_password"
