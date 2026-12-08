#!/usr/bin/env bash
# Behavioral tests for V8 doctor-only timeline reports.
# Runs after test-0007.sh in CI: V1-V7 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL (ex.: postgres://postgres:postgres@localhost:5432/oncotimeline_test)}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"

expect_fail() {
  if psql "$DATABASE_URL" -q -c "$2" 2>/dev/null; then
    echo "FALHOU: $1 (a operação deveria ter sido barrada)"
    exit 1
  else
    echo "ok: $1"
  fi
}

echo "== aplica migração V8 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V8__timeline_reports.sql

echo "== cria rascunho do médico vinculado =="
$PSQL <<'SQL'
INSERT INTO timeline_reports (
  patient_id, doctor_id, period_start, period_end, title,
  generated_content, edited_content, source_snapshot
)
SELECT id, doctor_id, '2026-04-01', '2026-04-30',
       'Relatório da linha do tempo', 'Texto gerado', 'Texto editado',
       '{"items":[]}'::jsonb
FROM patients WHERE nome = 'Maria Silva';
SQL

echo "== constraints de relatório =="
expect_fail "período invertido barrado" \
  "INSERT INTO timeline_reports (patient_id, doctor_id, period_start, period_end, title, generated_content, edited_content) SELECT id, doctor_id, '2026-05-01', '2026-04-01', 'Relatório', 'Gerado', 'Editado' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "texto editado vazio barrado" \
  "INSERT INTO timeline_reports (patient_id, doctor_id, title, generated_content, edited_content) SELECT id, doctor_id, 'Relatório', 'Gerado', '   ' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "versão negativa barrada" \
  "UPDATE timeline_reports SET version = -1;"

echo "== estado final =="
$PSQL -t -A -c "SELECT 'timeline_reports=' || count(*) FROM timeline_reports;"
echo "Todos os testes da migração V8 passaram."
