#!/usr/bin/env bash
# Behavioral tests for V15: audit anonymization on purge (M14).
# Runs after test-0014.sh in CI: V1-V14 and seed exist.
set -euo pipefail
: "${DATABASE_URL:?Defina DATABASE_URL}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"
expect_fail() {
  if psql "$DATABASE_URL" -q -c "$2" 2>/dev/null; then
    echo "FALHOU: $1"; exit 1
  else echo "ok: $1"; fi
}
echo "== aplica migração V15 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V15__audit_anonymization.sql
# Row as purge leaves it: patient gone (patient_id NULL), ids still present.
$PSQL -c "INSERT INTO audit_log (ator_tipo, ator_id, acao, resource_tipo, resource_id, patient_id, metadados, resultado) VALUES ('MEDICO', gen_random_uuid(), 'lab_alert.acknowledged', 'lab_alert', gen_random_uuid()::text, NULL, '{\"ruleCode\":\"hemoglobin\",\"documentCount\":2}'::jsonb, 'OK');"
echo "== anonimização permitida (só minimização) =="
$PSQL -c "UPDATE audit_log SET ator_id = NULL, resource_id = NULL, metadados = metadados - 'ruleCode' - 'termVersion' WHERE acao = 'lab_alert.acknowledged';"
left="$($PSQL -t -A -c "SELECT count(*) FROM audit_log WHERE acao='lab_alert.acknowledged' AND ator_id IS NULL AND resource_id IS NULL AND NOT (metadados ? 'ruleCode') AND metadados->>'documentCount'='2';")"
[ "$left" = "1" ] || { echo "FALHOU: anonimização não aplicada ($left)"; exit 1; }
echo "ok: ids e ruleCode removidos, contagens mantidas"
expect_fail "forjar metadados continua barrado" \
  "UPDATE audit_log SET metadados = '{\"documentCount\":99}'::jsonb WHERE acao='lab_alert.acknowledged';"
expect_fail "trocar ação continua barrado" \
  "UPDATE audit_log SET acao='x' WHERE acao='lab_alert.acknowledged';"
expect_fail "DELETE continua barrado" \
  "DELETE FROM audit_log WHERE acao='lab_alert.acknowledged';"
echo "ok: V15 audit anonymization"
