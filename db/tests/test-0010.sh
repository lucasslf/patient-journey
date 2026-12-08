#!/usr/bin/env bash
# Behavioral tests for V10 slot turnover + shared auth limiter.
# Runs after test-0009.sh in CI: V1-V9 and seed exist.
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

echo "== aplica migração V10 =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q \
  -f apps/api/src/main/resources/db/migration/V10__slot_turnover_auth_limiter.sql

echo "== seed: médico com 5 pacientes ocupa todas as vagas =="
$PSQL <<'SQL'
INSERT INTO users (email, senha_hash, papel) VALUES ('dra2@teste.br', 'hash', 'MEDICO');
INSERT INTO doctors (user_id, nome, crm, crm_uf)
SELECT id, 'Dra. Turnover', '654321', 'BA' FROM users WHERE email = 'dra2@teste.br';
SQL
for i in 1 2 3 4 5 6; do
  $PSQL -c "INSERT INTO users (email, senha_hash, papel) VALUES ('turnover$i@teste.br', 'hash', 'PACIENTE');"
done
for i in 1 2 3 4 5; do
  $PSQL -c "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Turnover $i', '1980-01-01', 'FEMININO', '(71) 90000-000$i', 'Salvador' FROM users u, doctors d WHERE u.email = 'turnover$i@teste.br' AND d.nome = 'Dra. Turnover';"
done
expect_fail "6º paciente barrado com 5 vagas ocupadas" \
  "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Turnover 6', '1980-01-01', 'FEMININO', '(71) 90000-0006', 'Salvador' FROM users u, doctors d WHERE u.email = 'turnover6@teste.br' AND d.nome = 'Dra. Turnover';"

echo "== arquivar libera a vaga; revincular sem vaga é barrado =="
$PSQL -c "UPDATE patients SET discharged_at = now(), discharged_by_doctor_id = doctor_id WHERE nome = 'Paciente Turnover 1';"
$PSQL -c "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'Paciente Turnover 6', '1980-01-01', 'FEMININO', '(71) 90000-0006', 'Salvador' FROM users u, doctors d WHERE u.email = 'turnover6@teste.br' AND d.nome = 'Dra. Turnover';"
echo "ok: novo paciente entrou na vaga liberada"
expect_fail "revincular arquivado sem vaga livre barrado" \
  "UPDATE patients SET discharged_at = NULL, discharged_by_doctor_id = NULL WHERE nome = 'Paciente Turnover 1';"
$PSQL -c "UPDATE patients SET discharged_at = now(), discharged_by_doctor_id = doctor_id WHERE nome = 'Paciente Turnover 2';"
$PSQL -c "UPDATE patients SET discharged_at = NULL, discharged_by_doctor_id = NULL WHERE nome = 'Paciente Turnover 1';"
echo "ok: revincular com vaga livre permitido"

echo "== constraints de arquivamento =="
expect_fail "discharged_at sem médico barrado" \
  "UPDATE patients SET discharged_at = now(), discharged_by_doctor_id = NULL WHERE nome = 'Paciente Turnover 3';"
expect_fail "arquivar por outro médico barrado" \
  "UPDATE patients SET discharged_at = now(), discharged_by_doctor_id = (SELECT id FROM doctors WHERE nome = 'Dra. Teste') WHERE nome = 'Paciente Turnover 3';"

echo "== limitador compartilhado: só hash, escopos válidos =="
$PSQL -c "INSERT INTO auth_attempt_failures (id, scope, attempt_key, failed_at) VALUES (gen_random_uuid(), 'login_identifier', repeat('a', 64), now());"
expect_fail "chave não-hash barrada" \
  "INSERT INTO auth_attempt_failures (id, scope, attempt_key, failed_at) VALUES (gen_random_uuid(), 'login_identifier', 'maria@example.com', now());"
expect_fail "escopo inválido barrado" \
  "INSERT INTO auth_attempt_failures (id, scope, attempt_key, failed_at) VALUES (gen_random_uuid(), 'login_email', repeat('b', 64), now());"

echo "Todos os testes da migração V10 passaram."
