# API REST (Patient Journey) — Fase 0

Java 21 + Spring Boot 4.1.3, Maven, Flyway. Implementa os endpoints da
Fase 0 do contrato (`docs/openapi.yaml`): auth (login/refresh/logout),
convites, cadastro com consentimento LGPD, termo vigente e perfil
(`/me`), com RBAC no servidor e auditoria append-only.

## Rodar

```bash
# Desenvolvimento (banco local; ver application.yml)
export DB_HOST=localhost DB_PORT=5432 DB_NAME=oncotimeline
export DB_PASSWORD=postgres
export JWT_SECRET='<ao menos 32 caracteres>'
mvn spring-boot:run
```

O Flyway aplica as migrações de `src/main/resources/db/migration/` na
subida (antes de aceitar tráfego). `ddl-auto: none` — o Hibernate nunca
toca no DDL; o schema é o do Flyway, ponto.

## Endpoints (Fase 0)

| Método | Rota | Papel | O que faz |
|---|---|---|---|
| POST | `/auth/login` | público | JWT (15 min) no JSON + refresh (30 dias) só em cookie HttpOnly |
| POST | `/auth/refresh` | público (cookie) | Rotaciona o cookie de refresh do papel (`X-Session-App`) |
| POST | `/auth/logout` | público (cookie) | Revoga o refresh e limpa o cookie (idempotente) |
| POST | `/auth/password` | autenticado | Altera a senha; revoga outras sessões, mantém esta com cookie novo |
| POST | `/invites` | MEDICO | Cria convite (limite: 5 vagas por médico) |
| GET | `/invites` | MEDICO | Lista os convites do médico |
| GET | `/invites/{id}` | MEDICO | Detalhe (só do próprio médico) |
| POST | `/invites/{id}/revogar` | MEDICO | Revoga convite pendente |
| POST | `/invites/{id}/reemitir` | MEDICO | Revoga o antigo e cria um novo link |
| GET | `/convites/{token}/validar` | público | Valida o link do convite |
| POST | `/cadastro?token=...` | público | Cria usuário + paciente + consentimento |
| GET | `/termos/consentimento/atual` | público | Termo vigente (versão, texto, hash) |
| GET | `/me` | autenticado | Perfil do usuário autenticado |
| GET | `/health` | público | `{"status":"ok"}` (health check do ALB) |

## Comportamentos obrigatórios (o contrato testa cada um)

1. **RBAC por endpoint, no servidor** — ver `docs/rbac.md` e a matriz de
   testes. Paciente só acessa o próprio `patient_id`; médico só os
   pacientes vinculados. Acesso cruzado retorna **403** (nunca 404, para
   não revelar existência).
2. **Cegueira do paciente é regra de serialização:** interpretação,
   conclusão extraída, insight, alerta, comentário médico e relatório não
   existem no serializer do papel paciente — em nenhum endpoint.
3. **Convites:** só o hash SHA-256 do token vai ao banco; o token em claro
   aparece uma única vez, na resposta de criação. Limite de 5 vagas por
   médico (pacientes vinculados + convites pendentes), checado na API
   dentro de uma transação; o trigger `check_doctor_slots()` no banco é
   rede de segurança.
4. **Consentimento LGPD (art. 11, I):** coletado no cadastro, com versão
   do termo + hash do texto + timestamp em `consent_records`. O hash
   enviado precisa ser o do termo vigente (`GET /termos/consentimento/atual`).
   O texto vive em `src/main/resources/termo-consentimento/` — **rascunho**:
   requer revisão de advogado antes do piloto.
5. **Auditoria:** todo evento de auth, consentimento e convite vai para
   `audit_log` (append-only; UPDATE/DELETE barrados por trigger).
   Taxonomia em plano técnico §7.1.
6. **Auth:** JWT curto (15 min, memória do navegador) + refresh rotacionado
   (30 dias, hash em `refresh_tokens`) só em cookie HttpOnly
   SameSite=Strict escopado a `/api/auth`, um por papel. Endpoints de auth
   exigem Origin/Referer da allowlist exata `AUTH_ALLOWED_ORIGINS` (CSRF);
   vazio falha fechado. Senhas com BCrypt (custo 12).
7. **Segredos:** senha do banco e segredo JWT vêm do Secrets Manager via
   variáveis injetadas pelo ECS (ver `infra/terraform/modules/ecs`). Nunca
   em código, variável de ambiente crua ou repositório.

## Decisões de implementação (aprenderam com o robocode, nov 2026)

- **Jackson 2 fixado em 2.18.3:** o Boot 4.1.3 empacota Jackson 3 e não
  põe Jackson 2 no classpath; o BOM não gerencia `com.fasterxml.jackson`.
  O código usa anotações Jackson 2 (`@JsonValue`, `@JsonCreator`).
- **Enum do banco em MAIÚSCULAS, API em minúsculas:** as labels do ENUM
  Postgres (`'MEDICO'`, `'PENDENTE'`, ...) mapeiam 1:1 para os enums Java
  via `@Enumerated(EnumType.STRING)`; a API serializa em minúsculas via
  `@JsonValue`.
- **`ddl-auto: none`:** o Flyway é o dono do schema; o Hibernate não
  valida nem gera DDL (a verificação real é o `@DataJpaTest` no CI +
  `flyway:validate`).

## Configuração (variáveis de ambiente, injetadas pelo ECS)

| Variável | Origem |
|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME` | Terraform (RDS) |
| `DB_PASSWORD` | Secrets Manager (segredo do RDS) |
| `JWT_SECRET` | Secrets Manager (segredo gerado no módulo ECS) |
| `S3_DOCUMENTS_BUCKET`, `S3_REPORTS_BUCKET` | Terraform (S3) |
| `SQS_EXTRACTION_QUEUE_URL` | Terraform (SQS) |
| `PORT` | 8080 (target group) |
| `APP_PUBLIC_URL` | URL pública do app (monta o link do convite) |
| `APP_INVITES_EXPIRY_DAYS` | Validade do convite (padrão: 30) |

## Seed de médicos (sem endpoint de cadastro de médico)

Siga `docs/doctor-onboarding.md`. O hash é gerado sem senha em argv:

```bash
mvn -q -pl api exec:java \
  -Dexec.mainClass="br.com.oncotimeline.common.BCryptHashGenerator"
# prompt no console/stdin; saída: somente o hash BCrypt
```

Não crie contas falsas, não reutilize staging em produção e não aprove
produção enquanto o hold estiver vigente.

## Testes

```bash
mvn verify   # unitários + @DataJpaTest (precisa de PostgreSQL local)
```

- `CryptoUtilsTest`, `JwtServiceTest`, `TermoConsentimentoServiceTest`,
  `InviteServiceTest` (Mockito), `GlobalExceptionHandlerTest` — sem
  contexto Spring, sem banco.
- `InviteTokenRepositoryTest` — `@DataJpaTest` contra PostgreSQL real:
  mapeamento JPA ↔ ENUMs e o trigger do limite de 5 vagas. No CI roda
  contra o serviço `postgres:16`; localmente, use
  `TEST_DB_URL=jdbc:postgresql://localhost:5432/oncotimeline_test`.

## Limitação conhecida (VM de desenvolvimento)

O Maven **não alcança o Maven Central desta VM** (o sandbox bloqueia os
clientes HTTP do Java no proxy de saída; curl/Python funcionam). O build
não pode ser verificado localmente — **a verificação é o job `api` do
GitHub Actions** (`.github/workflows/ci.yml`), que roda
`mvn verify` + `flyway:migrate`/`flyway:validate` contra PostgreSQL 16.
