# Banco de dados — migrações SQL (Flyway)

Migrações em SQL puro, versionadas pelo Flyway, em
`apps/api/src/main/resources/db/migration/` (`V1__init.sql`, `V2__...`, ...).
O Flyway roda na subida da API (antes de aceitar tráfego) e registra cada
migração aplicada em `flyway_schema_history`.

Nunca editar uma migração já aplicada em produção: correção é uma nova
migração (expandir/migrar/contrair).

## Migração V1 — Fundação (Fase 0)

Tabelas: `users`, `doctors`, `patients`, `invite_tokens`,
`consent_records`, `refresh_tokens`, `audit_log`.

Garantias verificadas por trigger/constraint (testes em
`db/tests/test-0001.sh`, rodados no CI contra PostgreSQL 16):

- `audit_log` é append-only (UPDATE/DELETE barrados por trigger).
- Um único consentimento ativo por paciente (índice parcial único).
- Convite `aceito` exige `patient_id` (CHECK).
- Limite de 5 vagas por médico (pacientes + convites pendentes) via
  trigger — rede de segurança; o enforcement principal é a API, dentro
  de uma transação.

## Grants (aplicar no deploy, com o papel da aplicação já criado)

```sql
REVOKE UPDATE, DELETE ON audit_log FROM <app_role>;
GRANT SELECT, INSERT ON audit_log TO <app_role>;
GRANT SELECT, INSERT, UPDATE, DELETE
  ON users, doctors, patients, invite_tokens, consent_records, refresh_tokens
  TO <app_role>;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO <app_role>;
```

O trigger `audit_log_immutable` já barra UPDATE/DELETE mesmo sem o REVOKE;
o REVOKE é a segunda camada.

## Testes locais

```bash
# PostgreSQL 16 local (ex.: docker ou instalado na máquina)
DATABASE_URL=postgres://postgres:postgres@localhost:5432/oncotimeline_test \
  bash db/tests/test-0001.sh
```

O script aplica a migração do zero e verifica cada garantia acima.
