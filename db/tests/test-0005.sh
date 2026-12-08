#!/usr/bin/env bash
# Behavioral tests for V5 manual_events.
# Runs after test-0001.sh and test-0003.sh in CI: V1-V3 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL (ex.: postgres://postgres:postgres@localhost:5432/oncotimeline_test)}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"

echo "== aplica migrações V4 e V5 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V4__extraction_claim.sql
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V5__manual_events.sql

expect_fail() {
  if psql "$DATABASE_URL" -q -c "$2" 2>/dev/null; then
    echo "FALHOU: $1 (a operação deveria ter sido barrada)"
    exit 1
  else
    echo "ok: $1"
  fi
}

echo "== evento manual válido, inclusive data futura =="
$PSQL <<'SQL'
INSERT INTO manual_events (patient_id, event_type, event_date, title)
SELECT id, 'MEDICAL_CONSULTATION', DATE '2027-01-15', 'Retorno agendado'
FROM patients WHERE nome = 'Maria Silva';
SQL

echo "== constraints de eventos manuais =="
expect_fail "título em branco barrado" \
  "INSERT INTO manual_events (patient_id, event_type, event_date, title) SELECT id, 'PROCEDURE', DATE '2026-04-18', '   ' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "título longo demais barrado" \
  "INSERT INTO manual_events (patient_id, event_type, event_date, title) SELECT id, 'PROCEDURE', DATE '2026-04-18', repeat('a', 121) FROM patients WHERE nome = 'Maria Silva';"
expect_fail "complemento do médico sem par barrado" \
  "INSERT INTO manual_events (patient_id, event_type, event_date, doctor_complement) SELECT id, 'CHEMOTHERAPY', DATE '2026-05-01', 'Ciclo 1' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "data implausível barrada" \
  "INSERT INTO manual_events (patient_id, event_type, event_date) SELECT id, 'SURGERY', DATE '1899-12-31' FROM patients WHERE nome = 'Maria Silva';"

echo "== estado final =="
$PSQL -t -A -c "SELECT 'manual_events=' || count(*) FROM manual_events;"
echo "Todos os testes da migração V5 passaram."
