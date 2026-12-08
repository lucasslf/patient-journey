#!/usr/bin/env bash
# Behavioral tests for V7 critical lab alerts (badge only).
# Runs after test-0006.sh in CI: V1-V6 and seed exist. The seed document is
# EXTRACTED with neutrophils 850/µL, so V7 must backfill one active alert.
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

echo "== documentos pré-V7: Hb crítica confirmada + percentual que não alerta =="
$PSQL <<'SQL'
INSERT INTO documents (
  patient_id, title, category, document_date, original_filename,
  content_type, size_bytes, storage_key, status, upload_expires_at,
  uploaded_at, queued_at, extracted_at, patient_confirmed_at
)
SELECT id, 'Hemograma confirmado', 'LABORATORY', '2026-04-19', 'hemograma2.pdf',
       'application/pdf', 1234, 'documents/test-0007/confirmed.pdf',
       'CONFIRMED', now() + interval '10 minutes', now(), now(), now(), now()
FROM patients WHERE nome = 'Maria Silva';

INSERT INTO lab_results (
  document_id, patient_id, parameter_code, parameter_name,
  value_numeric, comparator, unit, result_date
)
SELECT d.id, d.patient_id, 'hemoglobin', 'Hemoglobina', 7, '<', 'g/dL', '2026-04-19'
FROM documents d WHERE d.storage_key = 'documents/test-0007/confirmed.pdf';

INSERT INTO lab_results (
  document_id, patient_id, parameter_code, parameter_name,
  value_numeric, comparator, unit, result_date
)
SELECT d.id, d.patient_id, 'neutrophils_percent', 'Segmentados %', 1, '=', '%', '2026-04-19'
FROM documents d WHERE d.storage_key = 'documents/test-0007/confirmed.pdf';

INSERT INTO lab_results (
  document_id, patient_id, parameter_code, parameter_name,
  value_numeric, comparator, unit, result_date
)
SELECT d.id, d.patient_id, 'platelets', 'Plaquetas', 20000, '<=', '/µL', '2026-04-19'
FROM documents d WHERE d.storage_key = 'documents/test-0007/confirmed.pdf';
SQL

echo "== aplica migração V7 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V7__lab_alerts.sql

echo "== backfill cria só alertas definitivamente críticos =="
$PSQL <<'SQL'
DO $$
DECLARE
  total integer;
  neutrophils_state text;
  hemoglobin_state text;
BEGIN
  SELECT count(*) INTO total FROM lab_alerts WHERE status = 'ACTIVE';
  IF total <> 2 THEN
    RAISE EXCEPTION 'esperava 2 alertas ativos no backfill, veio %', total;
  END IF;
  SELECT source_state::text INTO neutrophils_state
    FROM lab_alerts WHERE rule_code = 'neutrophils_low';
  IF neutrophils_state <> 'EXTRACTED' THEN
    RAISE EXCEPTION 'neutrófilos deveria nascer EXTRACTED, veio %', neutrophils_state;
  END IF;
  SELECT source_state::text INTO hemoglobin_state
    FROM lab_alerts WHERE rule_code = 'hemoglobin_low';
  IF hemoglobin_state <> 'PATIENT_CONFIRMED' THEN
    RAISE EXCEPTION 'hemoglobina deveria nascer PATIENT_CONFIRMED, veio %', hemoglobin_state;
  END IF;
  IF EXISTS (SELECT 1 FROM lab_alerts WHERE rule_code = 'platelets_low') THEN
    RAISE EXCEPTION 'plaquetas <= 20000 não deveria alertar';
  END IF;
END $$;
SQL

echo "== constraints de alertas =="
expect_fail "alerta aberto duplicado no documento/regra barrado" \
  "INSERT INTO lab_alerts (patient_id, doctor_id, document_id, rule_code, parameter_code, parameter_name, value_numeric, comparator, unit, threshold_numeric, source_state) SELECT a.patient_id, a.doctor_id, a.document_id, a.rule_code, a.parameter_code, a.parameter_name, a.value_numeric, a.comparator, a.unit, a.threshold_numeric, a.source_state FROM lab_alerts a WHERE a.rule_code = 'neutrophils_low';"
expect_fail "regra com limiar errado barrada" \
  "INSERT INTO lab_alerts (patient_id, doctor_id, document_id, rule_code, parameter_code, parameter_name, value_numeric, comparator, unit, threshold_numeric, source_state) SELECT a.patient_id, a.doctor_id, a.document_id, 'platelets_low', 'platelets', 'Plaquetas', 100, '=', '/µL', 999, 'EXTRACTED' FROM lab_alerts a WHERE a.rule_code = 'neutrophils_low';"
expect_fail "ciclo de vida inconsistente barrado" \
  "UPDATE lab_alerts SET status = 'ACKNOWLEDGED' WHERE rule_code = 'neutrophils_low';"

echo "== estado final =="
$PSQL -t -A -c "SELECT 'active_lab_alerts=' || count(*) FROM lab_alerts WHERE status = 'ACTIVE';"
$PSQL -t -A -c "SELECT 'lab_alert_created_audit=' || count(*) FROM audit_log WHERE acao = 'lab_alert.created';"
echo "Todos os testes da migração V7 passaram."
