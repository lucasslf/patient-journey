#!/usr/bin/env bash
# Testes comportamentais da migração V1 (Fase 0).
# Uso local:  DATABASE_URL=postgres://... ./db/tests/test-0001.sh
# Uso no CI:  o job `database` sobe um postgres:16 e define DATABASE_URL.
# Cada caso "espera falha" verifica que o banco barrou a operação.
set -euo pipefail

: "${DATABASE_URL:?Defina DATABASE_URL (ex.: postgres://postgres:postgres@localhost:5432/oncotimeline_test)}"

# Roda a partir da raiz do repo, qualquer que seja o diretório atual.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PSQL="psql $DATABASE_URL -v ON_ERROR_STOP=1 -q"

echo "== aplica a migração V1 (Flyway) =="
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -q -f "$ROOT/apps/api/src/main/resources/db/migration/V1__init.sql"

echo "== seed: 1 médica + 1 paciente =="
$PSQL <<'SQL'
INSERT INTO users (email, senha_hash, papel) VALUES ('dra@teste.br', 'hash', 'MEDICO');
INSERT INTO doctors (user_id, nome, crm, crm_uf)
SELECT id, 'Dra. Teste', '123456', 'BA' FROM users WHERE email = 'dra@teste.br';
INSERT INTO users (email, senha_hash, papel) VALUES ('paciente@teste.br', 'hash', 'PACIENTE');
INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade)
SELECT u.id, d.id, 'Maria Silva', '1978-04-12', 'FEMININO', '(71) 99999-0000', 'Salvador'
FROM users u, doctors d WHERE u.email = 'paciente@teste.br' AND d.nome = 'Dra. Teste';
SQL

expect_fail() { # $1 = descrição, $2 = SQL que deve falhar
  if psql "$DATABASE_URL" -q -c "$2" 2>/dev/null; then
    echo "FALHOU: $1 (a operação deveria ter sido barrada)"
    exit 1
  else
    echo "ok: $1"
  fi
}

echo "== audit_log é append-only =="
$PSQL -c "INSERT INTO audit_log (ator_tipo, acao, resource_tipo, resultado) VALUES ('MEDICO', 'login', 'sessao', 'OK');"
expect_fail "UPDATE em audit_log barrado" "UPDATE audit_log SET resultado = 'ERRO';"
expect_fail "DELETE em audit_log barrado" "DELETE FROM audit_log;"

echo "== um único consentimento ativo por paciente =="
$PSQL -c "INSERT INTO consent_records (patient_id, versao_termo, texto_hash) SELECT id, '2026-11-30-v1', 'abc123' FROM patients WHERE nome = 'Maria Silva';"
expect_fail "segundo consentimento ativo barrado" \
  "INSERT INTO consent_records (patient_id, versao_termo, texto_hash) SELECT id, '2026-11-30-v1', 'abc123' FROM patients WHERE nome = 'Maria Silva';"

echo "== convite aceito exige patient_id =="
expect_fail "convite aceito sem patient_id barrado" \
  "INSERT INTO invite_tokens (doctor_id, token_hash, status, expira_em) SELECT id, 'hash-sem-paciente', 'ACEITO', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Teste';"

echo "== limite de 5 vagas por médico (1 paciente + 4 convites ok; 5º convite e 2º paciente barrados) =="
for i in 1 2 3 4; do
  $PSQL -c "INSERT INTO invite_tokens (doctor_id, token_hash, expira_em) SELECT id, 'h$i', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Teste';"
done
expect_fail "5º convite pendente barrado" \
  "INSERT INTO invite_tokens (doctor_id, token_hash, expira_em) SELECT id, 'h5', now() + interval '30 days' FROM doctors WHERE nome = 'Dra. Teste';"
$PSQL -c "INSERT INTO users (email, senha_hash, papel) VALUES ('paciente2@teste.br', 'hash', 'PACIENTE');"
expect_fail "2º paciente com as 5 vagas ocupadas barrado" \
  "INSERT INTO patients (user_id, doctor_id, nome, data_nascimento, sexo, telefone, cidade) SELECT u.id, d.id, 'João Silva', '1980-01-01', 'MASCULINO', '(71) 98888-0000', 'Salvador' FROM users u, doctors d WHERE u.email = 'paciente2@teste.br' AND d.nome = 'Dra. Teste';"

echo "== estado final =="
$PSQL -t -A -c "SELECT 'audit_log=' || count(*) FROM audit_log;"
$PSQL -t -A -c "SELECT 'convites_pendentes=' || count(*) FROM invite_tokens WHERE status = 'PENDENTE';"
echo "Todos os testes da migração V1 passaram."
