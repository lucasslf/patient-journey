#!/usr/bin/env bash
# Behavioral tests for V3 documents/lab_results.
# Runs after db/tests/test-0001.sh in CI: V1 and its seed already exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL (ex.: postgres://postgres:postgres@localhost:5432/oncotimeline_test)}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"

echo "== aplica migrações V2 e V3 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V2__trigger_slots_errcode.sql
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V3__documents.sql

expect_fail() {
  if psql "$DATABASE_URL" -q -c "$2" 2>/dev/null; then
    echo "FALHOU: $1 (a operação deveria ter sido barrada)"
    exit 1
  else
    echo "ok: $1"
  fi
}

echo "== documento válido + resultado normalizado =="
$PSQL <<'SQL'
INSERT INTO documents (
  patient_id, title, category, document_date, original_filename,
  content_type, size_bytes, storage_key, status, upload_expires_at,
  uploaded_at, queued_at, extracted_at, objective_data, doctor_only_data
)
SELECT id, 'Hemograma', 'LABORATORY', '2026-04-18', 'hemograma.pdf',
       'application/pdf', 1234, 'documents/test-0003/original.pdf',
       'EXTRACTED', now() + interval '10 minutes', now(), now(), now(),
       '{"examName":"Hemograma"}'::jsonb,
       '{"conclusion":"doctor only"}'::jsonb
FROM patients WHERE nome = 'Maria Silva';

INSERT INTO lab_results (
  document_id, patient_id, parameter_code, parameter_name,
  value_numeric, unit, original_value, original_unit, result_date
)
SELECT d.id, d.patient_id, 'neutrophils', 'Segmentados',
       850, '/µL', '850', '/mm3', '2026-04-18'
FROM documents d WHERE d.storage_key = 'documents/test-0003/original.pdf';
SQL

echo "== constraints de documentos =="
expect_fail "documento acima de 25 MiB barrado" \
  "INSERT INTO documents (patient_id, title, original_filename, content_type, size_bytes, storage_key, upload_expires_at) SELECT id, 'Grande', 'grande.pdf', 'application/pdf', 26214401, 'documents/too-large/original.pdf', now() + interval '10 minutes' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "objective_data não-objeto barrado" \
  "INSERT INTO documents (patient_id, title, original_filename, content_type, size_bytes, storage_key, upload_expires_at, objective_data) SELECT id, 'Inválido', 'invalido.pdf', 'application/pdf', 10, 'documents/invalid-json/original.pdf', now() + interval '10 minutes', '[]'::jsonb FROM patients WHERE nome = 'Maria Silva';"
expect_fail "confirmação sem extração barrada" \
  "UPDATE documents SET patient_confirmed_at = now(), extracted_at = NULL WHERE storage_key = 'documents/test-0003/original.pdf';"

echo "== constraints de lab_results =="
expect_fail "parâmetro duplicado no documento barrado" \
  "INSERT INTO lab_results (document_id, patient_id, parameter_code, parameter_name, value_numeric, unit) SELECT id, patient_id, 'neutrophils', 'Segmentados', 900, '/µL' FROM documents WHERE storage_key = 'documents/test-0003/original.pdf';"
expect_fail "comparador inválido barrado" \
  "INSERT INTO lab_results (document_id, patient_id, parameter_code, parameter_name, value_numeric, comparator, unit) SELECT id, patient_id, 'hemoglobin', 'Hemoglobina', 6.8, '!=', 'g/dL' FROM documents WHERE storage_key = 'documents/test-0003/original.pdf';"

echo "== estado final =="
$PSQL -t -A -c "SELECT 'documents=' || count(*) FROM documents;"
$PSQL -t -A -c "SELECT 'lab_results=' || count(*) FROM lab_results;"
echo "Todos os testes da migração V3 passaram."
