#!/usr/bin/env bash
# Behavioral tests for V9 LGPD deletion/purge state.
# Runs after test-0008.sh in CI: V1-V8 and seed exist.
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

echo "== aplica migração V9 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V9__lgpd_rights.sql

echo "== constraints de exclusão/purga =="
expect_fail "deletion_requested_at sem purge_after barrado" \
  "UPDATE patients SET deletion_requested_at = now() WHERE nome = 'Maria Silva';"
expect_fail "purge_after anterior ao pedido barrado" \
  "UPDATE patients SET deletion_requested_at = now(), purge_after = now() - interval '1 day' WHERE nome = 'Maria Silva';"
expect_fail "purge_started_at sem pedido barrado" \
  "UPDATE patients SET purge_started_at = now() WHERE nome = 'Maria Silva';"

echo "== pedido de exclusão mantém vaga ocupada =="
$PSQL <<'SQL'
UPDATE patients
SET deletion_requested_at = now(), purge_after = now() + interval '30 days'
WHERE nome = 'Maria Silva';
INSERT INTO audit_log (ator_tipo, acao, resource_tipo, patient_id, metadados, resultado)
SELECT 'PACIENTE', 'account.deletion_requested', 'account', id,
       '{"purgeAfterDays":30}'::jsonb, 'OK'
FROM patients WHERE nome = 'Maria Silva';
SQL
expect_fail "novo paciente barrado enquanto exclusão não purgou (vaga ocupada)" \
  "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'João Silva', '1980-01-01', 'MASCULINO', '(71) 98888-0000', 'Salvador' FROM users u, doctors d WHERE u.email = 'paciente2@teste.br' AND d.nome = 'Dra. Teste';"

echo "== purga remove dependências e minimiza auditoria =="
$PSQL <<'SQL'
DO $$
DECLARE
  pid UUID;
BEGIN
  SELECT id INTO pid FROM patients WHERE nome = 'Maria Silva';
  DELETE FROM lab_alerts WHERE patient_id = pid;
  DELETE FROM timeline_reports WHERE patient_id = pid;
  DELETE FROM lab_results WHERE patient_id = pid;
  DELETE FROM documents WHERE patient_id = pid;
  DELETE FROM manual_events WHERE patient_id = pid;
  DELETE FROM consent_records WHERE patient_id = pid;
  DELETE FROM invite_tokens WHERE patient_id = pid;
  DELETE FROM patients WHERE id = pid;
END $$;
SQL

remaining="$($PSQL -t -A -c "SELECT count(*) FROM audit_log WHERE acao = 'account.deletion_requested' AND patient_id IS NULL;")"
if [ "$remaining" != "1" ]; then
  echo "FALHOU: auditoria minimizada deveria permanecer com patient_id NULL (count=$remaining)"
  exit 1
fi
echo "ok: auditoria retida com patient_id NULL"
expect_fail "UPDATE direto em audit_log continua barrado" \
  "UPDATE audit_log SET resultado = 'ERRO' WHERE acao = 'account.deletion_requested';"
expect_fail "DELETE direto em audit_log continua barrado" \
  "DELETE FROM audit_log WHERE acao = 'account.deletion_requested';"

echo "== vaga libera só após purga =="
$PSQL -c "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'João Silva', '1980-01-01', 'MASCULINO', '(71) 98888-0000', 'Salvador' FROM users u, doctors d WHERE u.email = 'paciente2@teste.br' AND d.nome = 'Dra. Teste';"

echo "Todos os testes da migração V9 passaram."
