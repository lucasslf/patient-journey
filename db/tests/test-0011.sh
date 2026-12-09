#!/usr/bin/env bash
# Behavioral tests for V11: fifth-slot registration consuming its invite
# (H1) and patients.version optimistic-lock column (H2).
# Runs after test-0010.sh in CI: V1-V10 and seed exist.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL}"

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

echo "== aplica migração V11 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V11__slot_consumption_patient_version.sql

echo "== seed: médica com 4 pacientes + 1 convite pendente (5 vagas) =="
$PSQL <<'SQL'
INSERT INTO users (email, senha_hash, papel) VALUES ('dra.slot@teste.br', 'hash', 'MEDICO');
INSERT INTO doctors (user_id, nome, crm, crm_uf)
SELECT id, 'Dra. Slot', '111222', 'BA' FROM users WHERE email = 'dra.slot@teste.br';
INSERT INTO invite_tokens (doctor_id, token_hash, expira_em)
SELECT id, 'slot-invite-hash', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Slot';
SQL
for i in 1 2 3 4 5 6; do
  $PSQL -c "INSERT INTO users (email, senha_hash, papel) VALUES ('slot$i@teste.br', 'hash', 'PACIENTE');"
done
for i in 1 2 3 4; do
  $PSQL -c "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Slot $i', '1980-01-01', 'FEMININO', '(71) 90000-100$i', 'Salvador' FROM users u, doctors d WHERE u.email = 'slot$i@teste.br' AND d.nome = 'Dra. Slot';"
done

expect_fail "paciente direto com as 5 vagas ocupadas barrado" \
  "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Slot 5', '1980-01-01', 'FEMININO', '(71) 90000-1005', 'Salvador' FROM users u, doctors d WHERE u.email = 'slot5@teste.br' AND d.nome = 'Dra. Slot';"

echo "== cadastro consumindo o convite preenche a 5ª vaga =="
$PSQL <<'SQL'
BEGIN;
SELECT set_config('app.consuming_invite_id',
                  (SELECT id::text FROM invite_tokens WHERE token_hash = 'slot-invite-hash'),
                  true);
INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade)
SELECT u.id, d.id, 'Paciente Slot 5', '1980-01-01', 'FEMININO', '(71) 90000-1005', 'Salvador'
FROM users u, doctors d WHERE u.email = 'slot5@teste.br' AND d.nome = 'Dra. Slot';
UPDATE invite_tokens
SET status = 'ACEITO',
    patient_id = (SELECT id FROM patients WHERE nome = 'Paciente Slot 5'),
    usado_em = now()
WHERE token_hash = 'slot-invite-hash';
COMMIT;
SQL
echo "ok: 5º paciente entrou consumindo o convite"

expect_fail "6º paciente barrado" \
  "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Slot 6', '1980-01-01', 'FEMININO', '(71) 90000-1006', 'Salvador' FROM users u, doctors d WHERE u.email = 'slot6@teste.br' AND d.nome = 'Dra. Slot';"
expect_fail "novo convite com 5 pacientes barrado" \
  "INSERT INTO invite_tokens (doctor_id, token_hash, expira_em) SELECT id, 'slot-extra-hash', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Slot';"

echo "== reemissão: revogar libera a vaga do convite substituído =="
$PSQL <<'SQL'
INSERT INTO users (email, senha_hash, papel) VALUES ('dra.reissue@teste.br', 'hash', 'MEDICO');
INSERT INTO doctors (user_id, nome, crm, crm_uf)
SELECT id, 'Dra. Reissue', '333444', 'BA' FROM users WHERE email = 'dra.reissue@teste.br';
INSERT INTO invite_tokens (doctor_id, token_hash, expira_em)
SELECT id, 'reissue-old-hash', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Reissue';
SQL
for i in 1 2 3 4; do
  $PSQL -c "INSERT INTO users (email, senha_hash, papel) VALUES ('reissue$i@teste.br', 'hash', 'PACIENTE');"
  $PSQL -c "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Reissue $i', '1980-01-01', 'FEMININO', '(71) 90000-200$i', 'Salvador' FROM users u, doctors d WHERE u.email = 'reissue$i@teste.br' AND d.nome = 'Dra. Reissue';"
done
$PSQL <<'SQL'
BEGIN;
UPDATE invite_tokens SET status = 'REVOGADO', revogado_em = now()
WHERE token_hash = 'reissue-old-hash';
INSERT INTO invite_tokens (doctor_id, token_hash, expira_em)
SELECT id, 'reissue-new-hash', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Reissue';
COMMIT;
SQL
echo "ok: convite reemitido na mesma vaga"

echo "== patients.version: default 0, nunca negativo, predicado otimista =="
$PSQL -t -A -c "SELECT 'version=' || version FROM patients WHERE nome = 'Paciente Slot 5';" | grep -qx 'version=0'
expect_fail "version negativa barrada" \
  "UPDATE patients SET version = -1 WHERE nome = 'Paciente Slot 5';"
# Optimistic-lock predicate: first writer at version 0 wins, stale writer
# at version 0 then matches no row.
$PSQL -c "UPDATE patients SET tratamento_atual = 'novo', version = version + 1 WHERE nome = 'Paciente Slot 5' AND version = 0;"
stale_rows="$($PSQL -t -A -c "WITH stale AS (UPDATE patients SET tratamento_atual = 'velho', version = version + 1 WHERE nome = 'Paciente Slot 5' AND version = 0 RETURNING id) SELECT count(*) FROM stale;")"
if [ "$stale_rows" != "0" ]; then
  echo "FALHOU: escritor desatualizado deveria afetar 0 linhas (afetou $stale_rows)"
  exit 1
fi
echo "ok: escritor desatualizado afeta 0 linhas"

echo "Todos os testes da migração V11 passaram."
