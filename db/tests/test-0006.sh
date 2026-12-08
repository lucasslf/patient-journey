#!/usr/bin/env bash
# Behavioral tests for V6 doctor document review flags.
# Runs after test-0005.sh in CI: V1-V5 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL (ex.: postgres://postgres:postgres@localhost:5432/oncotimeline_test)}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"

echo "== aplica migração V6 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V6__doctor_document_review_flags.sql

echo "== flags nascem falsas e podem ser marcadas pelo médico =="
$PSQL <<'SQL'
DO $$
DECLARE
  relevant boolean;
  include_in_report boolean;
BEGIN
  SELECT doctor_relevant, include_in_report
    INTO relevant, include_in_report
    FROM documents
   WHERE storage_key = 'documents/test-0003/original.pdf';
  IF relevant OR include_in_report THEN
    RAISE EXCEPTION 'flags deveriam nascer falsas';
  END IF;
END $$;

UPDATE documents
   SET doctor_relevant = TRUE,
       include_in_report = TRUE
 WHERE storage_key = 'documents/test-0003/original.pdf';
SQL

echo "== estado final =="
$PSQL -t -A -c "SELECT 'doctor_relevant=' || count(*) FROM documents WHERE doctor_relevant;"
$PSQL -t -A -c "SELECT 'include_in_report=' || count(*) FROM documents WHERE include_in_report;"
echo "Todos os testes da migração V6 passaram."
