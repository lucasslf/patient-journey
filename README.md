# Patient Journey (OncoTimeline)

App para pacientes oncológicos e seus médicos: o paciente envia resultados
de exames, a IA extrai os dados objetivos e monta uma linha do tempo da
jornada; o médico acompanha, valida e gera relatórios. O produto **organiza,
não orienta** — não sugere conduta clínica.

- **Idioma:** pt-BR em interface e documentos.
- **Região:** AWS sa-east-1 (São Paulo). Infra paga e próxima da de
  produção desde o dia um.
- **Acesso:** só o paciente e o médico responsável veem dados clínicos.
  Não existe papel de admin no MVP.

## Monorepo

```
apps/
  api/           API REST — Java 21 + Spring Boot 4.1.3, Maven, Flyway (ECS Fargate)
  web-doctor/    Web do médico — Next.js + TypeScript, SSR (basePath /medico)
  web-patient/   App do paciente — PWA, Next.js + TypeScript, export estático
  worker/        Worker de extração — Lambda Java 21 + Bedrock (ver apps/worker/README.md)
  document-core/ Lógica compartilhada API/worker (normalização laboratorial)
infra/
  terraform/     VPC, ECS, RDS PostgreSQL, S3, SQS + Lambda, CloudFront, alarmes
db/
  tests/         Testes comportamentais da migração V1 (Flyway)
docs/
  openapi.yaml   Contrato da API — Fase 0 (auth, convites, cadastro, consentimento)
  rbac.md        Regras de acesso + matriz de testes do critério de saída
  decisions.md   Decisões tomadas nesta fundação (e o que ficou aberto)
  deploy.md      O que o usuário precisa fornecer para o primeiro deploy
.github/workflows/
  ci.yml         lint/typecheck/test/build + terraform validate + migração + OpenAPI
  deploy.yml     staging automático; produção com aprovação (environment)
```

## Estado (Fase 0 — Fundação, Épico 1: US-01, US-02, US-03)

Pronto: infra como código (Terraform validado), schema do banco (migração
V1 aplicada e testada em PostgreSQL 16), contrato OpenAPI da Fase 0, CI/CD,
shells das duas frentes web (Next.js com build verificado) e **a API da
Fase 0 implementada** (Java 21 + Spring Boot 4.1.3: auth JWT + refresh,
convites com limite de 5 vagas, cadastro com consentimento LGPD, auditoria
append-only — ver `apps/api/README.md`).

Verificação pendente: o build Maven **não roda nesta VM** (o sandbox
bloqueia o acesso do Java ao Maven Central); a verificação é o job `api`
do GitHub Actions, que roda `mvn verify` + Flyway contra PostgreSQL 16.
Antes do piloto, ainda falta: domínio + HTTPS, seed dos médicos e revisão
jurídica do termo de consentimento (ver `docs/deploy.md`).

## Desenvolvimento local

```bash
# web do médico
cd apps/web-doctor && npm install && npm run dev   # http://localhost:3000/medico

# app do paciente
cd apps/web-patient && npm install && npm run dev  # http://localhost:3000/pt-BR

# migração (precisa de um PostgreSQL 16 local)
DATABASE_URL=postgres://... bash db/tests/test-0001.sh
```

## Deploy

Ver `docs/deploy.md` — lista exata do que o usuário precisa fornecer
(conta AWS, role OIDC, e-mail de alertas, domínio) e o passo a passo do
primeiro deploy.
