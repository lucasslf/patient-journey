# Deploy — o que o usuário precisa fornecer (Fase 0)

Nenhum recurso AWS foi provisionado aqui: não há credenciais conectadas
nesta máquina. Abaixo está **tudo** que o usuário precisa fornecer para o
primeiro deploy, e o passo a passo.

## 1. O que o usuário precisa fornecer

| Item | Para quê | Onde configurar |
|---|---|---|
| Conta AWS com acesso administrativo (ou poder de criar roles, S3, RDS, ECS) | Criar a infra e o acesso do CI | — |
| E-mail de alertas | Assinar o tópico SNS (billing $60/mês, ECS, RDS, ALB) | `alert_email` no `terraform.tfvars` de cada ambiente |
| Domínio (quando existir) | Trocar os placeholders `patient-journey.local` e ligar HTTPS | `docs/openapi.yaml`, Terraform (ACM), CloudFront |
| Role OIDC para o GitHub Actions | Deploy sem guardar chave AWS no GitHub | Secret `AWS_DEPLOY_ROLE_ARN` no repositório |
| ID da conta AWS | O CI monta os ARNs (ECR, etc.) | Secret `AWS_ACCOUNT_ID` no repositório |
| Ambiente `production` no GitHub | Gate de aprovação do deploy de produção | Settings > Environments > production > Required reviewers |

**Não é preciso fornecer:** senha do banco (gerada pelo Terraform e
guardada no Secrets Manager), segredo JWT (idem), chave de API de LLM (o
worker usa Amazon Bedrock com a role IAM da Lambda — sem chave).

## 2. Bootstrap — uma vez (conta AWS)

State remoto do Terraform (bucket + trava). Rodar uma vez, com a AWS CLI
autenticada na conta:

```bash
export AWS_REGION=sa-east-1
aws s3api create-bucket --bucket oncotimeline-terraform-state \
  --region sa-east-1 --create-bucket-configuration LocationConstraint=sa-east-1
aws s3api put-bucket-versioning --bucket oncotimeline-terraform-state \
  --versioning-configuration Status=Enabled
aws dynamodb create-table --table-name oncotimeline-terraform-lock \
  --attribute-definitions AttributeName=LockID,AttributeType=S \
  --key-schema AttributeName=LockID,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST --region sa-east-1
# Endurecer o bucket de state (conferir também em conta já existente):
aws s3api put-public-access-block --bucket oncotimeline-terraform-state \
  --public-access-block-configuration \
  BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
aws s3api put-bucket-encryption --bucket oncotimeline-terraform-state \
  --server-side-encryption-configuration \
  '{"Rules":[{"ApplyServerSideEncryptionByDefault":{"SSEAlgorithm":"AES256"}}]}'
```

Se quiser outro nome de bucket, trocar em
`infra/terraform/envs/*/main.tf` (bloco `backend "s3"`).

## 3. Role OIDC para o CI (uma vez)

Criar na AWS uma role com:

- Provedor OIDC `token.actions.githubusercontent.com`, com condição de
  `sub` restrita a este repositório (`repo:lucasslf/patient-journey:*`).
- Política com permissões de deploy (EC2/VPC, ECS, ECR, RDS, S3,
  SQS/Lambda, CloudFront, CloudWatch, SNS, Secrets Manager, IAM
  `PassRole` para as roles do ECS/Lambda). Começar com uma política
  restrita ao projeto (recursos com prefixo `oncotimeline-*`).
- **Adições codificadas:** `infra/iam/github-deploy-policy-additions.json`
  é a fonte das permissões que já precisaram ser adicionadas à mão na role
  de deploy e não podem regredir num rebuild: retenção zero do Bedrock
  (`bedrock:Put/GetAccountDataRetention`, recurso `*` — a API é de conta),
  event source mappings da Lambda do worker (escopo
  `event-source-mapping:*` na conta/região) e origin request policies do
  CloudFront (CRUD escopado a `origin-request-policy/*` +
  `cloudfront:ListOriginRequestPolicies` em `*`, que a AWS exige) e o
  log group gerenciado da Lambda do worker (`logs:CreateLogGroup`/
  `PutRetentionPolicy`/`TagResource`/`UntagResource`/
  `ListTagsForResource` escopados a
  `log-group:/aws/lambda/oncotimeline-*`; adicionado live em 2026-12-09
  quando o deploy de staging falhou sem ele).
  Substituir `<AWS_ACCOUNT_ID>` ao aplicar; não alargar além disso sem
  registrar em `docs/decisions.md`. Acesso ao modelo Anthropic liberado na
  conta/região continua pré-requisito do worker (console do Bedrock →
  Model access / Marketplace, se exigido).
- Anotar o ARN e colocar no secret `AWS_DEPLOY_ROLE_ARN`.

### 3.1 Split de roles staging × produção (H7, adversarial 2026-12-08)

O workflow já separa build (sem credenciais) de deploy e assume roles
distintas por environment, com fallback temporário para o secret legado
`AWS_DEPLOY_ROLE_ARN`. Para completar o split **na AWS/GitHub** (mudança
live, feita pelo dono da conta — não é feita por PR):

1. Criar duas roles OIDC: `github-patient-journey-deploy-staging` e
   `github-patient-journey-deploy-production`, provedor
   `token.actions.githubusercontent.com`, audience `sts.amazonaws.com`.
2. Trust policy de cada uma restrita ao environment correspondente:
   `sub = repo:lucasslf/patient-journey:environment:staging` (resp.
   `:environment:production`) — sem wildcard de ref/branch.
3. Política de permissões de cada role escopada aos recursos do seu
   ambiente (prefixo `oncotimeline-staging-*` resp.
   `oncotimeline-production-*`; state: só a chave
   `staging/terraform.tfstate` resp. `production/terraform.tfstate` no
   bucket `oncotimeline-terraform-state` + lock correspondente), incluindo
   as adições codificadas em `infra/iam/github-deploy-policy-additions.json`
   (Bedrock retenção é de conta — manter nas duas ou só em staging, já que
   o job de staging roda antes; event source mappings/origin policies só
   onde o Terraform do ambiente os gerencia).
4. GitHub: criar o environment `staging` (sem revisores; ele existe para
   escopar secret + claim OIDC) e cadastrar os secrets de environment
   `AWS_STAGING_DEPLOY_ROLE_ARN` (em `staging`) e
   `AWS_PRODUCTION_DEPLOY_ROLE_ARN` (em `production`). Manter revisores
   obrigatórios em `production`.
5. Após um deploy de staging verde com a role nova, remover o secret de
   repositório `AWS_DEPLOY_ROLE_ARN` e a role única antiga; remover então
   o fallback `|| secrets.AWS_DEPLOY_ROLE_ARN` do workflow.

Até o passo 5, staging e produção ainda compartilham a role legada — o
isolamento build×credencial já vale, o split de blast radius entre
ambientes só vale após os passos acima.

## 4. Primeiro deploy (staging)

```bash
cd infra/terraform/envs/staging
cp terraform.tfvars.example terraform.tfvars   # preencher alert_email
terraform init
terraform apply   # cria VPC, RDS, S3, ALB, ECR, filas, CloudFront, alarmes
                  # (serviços ECS ainda não são criados: sem imagens)
```

Depois, um push para `main` dispara o deploy: o CI constrói a imagem da
web do médico, publica no ECR, aplica o Terraform com `web_image` (o
serviço ECS é criado) e publica o PWA no S3 + invalida o CloudFront.

## 5. Produção (piloto)

Mesmos passos em `infra/terraform/envs/production`. O deploy de produção
só acontece após aprovação no GitHub Environment `production` (configurar
os revisores — sem isso, o job fica parado aguardando aprovação).
**Hold vigente:** não aprovar produção até os médicos verem o produto.

## 6. Antes do piloto — pendências que não bloqueiam a Fase 0

- **Domínio + HTTPS:** hoje ALB e CloudFront são HTTP. Com o domínio:
  certificado ACM (us-east-1 para o CloudFront, sa-east-1 para o ALB),
  listener 443 + redirect 80→443, trocar `origin_protocol_policy` para
  `https-only` e os `servers` de `docs/openapi.yaml`.
- **API:** implementada (Java 21 + Spring Boot, ver `apps/api/README.md`).
  O deploy publica a imagem no ECR e informa `api_image` ao Terraform
  (jobs `deploy-api-*` no CI). Sem a imagem, o serviço da API não existe
  e o ALB responde 503 em `/api/*`.
- **Worker Lambda:** implementado (Java 21 + Bedrock, ver
  `apps/worker/README.md`), ligado só em staging. Produção continua com
  `enable_worker = false` até aprovação explícita — ligar exige revisar a
  residência da inferência (profile global) e o consentimento.
- **CORS do bucket de documentos:** staging permite só a origem CloudFront
  exata. Produção fica sem regra até `documents_cors_allowed_origins` ser
  definido com a origem HTTPS real (sem wildcard/path); definir antes do
  piloto ou upload/download pré-assinado do navegador falha.
- **Cookie de refresh/CSRF:** a mesma lista de origens exatas alimenta
  `AUTH_ALLOWED_ORIGINS` na API (allowlist de Origin nos endpoints de auth)
  e `AUTH_COOKIE_SECURE=true` é fixo no ECS. Produção sem origem configurada
  falha fechado no login/refresh — definir a origem real junto com o domínio
  antes de promover. Em `/api/*` o CloudFront usa CachingDisabled +
  origin request policy (`allViewerAndWhitelistCloudFront`): encaminha
  todos os headers do viewer (`Authorization`, `Origin`/`Referer`,
  `X-Session-App`, ...), cookies e query, e adiciona
  `CloudFront-Viewer-Address` para o balde de IP hasheado do limitador de
  auth. Header `CloudFront-*` **não** pode ir no `forwarded_values`
  legado — a AWS rejeita no apply (staging caiu em 2026-12-08: o apply
  destruiu os serviços ECS antes de o CloudFront rejeitar a atualização,
  e os jobs que recriam os serviços foram pulados). O CI barra isso com
  `infra/terraform/scripts/check-cloudfront-forwarded-headers.py`.
  Desenvolvimento local HTTP exige explicitamente
  `AUTH_COOKIE_SECURE=false` + origens locais (ver `apps/api/README.md`).
- **Onboarding de médicos:** seguir `docs/doctor-onboarding.md`. Não criar
  contas de produção nem aprovar deploy de produção até os médicos verem o
  produto e o hold ser explicitamente retirado.

## 7. Custos

Envelope do piloto: **$25–60/mês**. O maior item fixo é o NAT Gateway
(~$32/mês em sa-east-1). O alarme de billing em **$60/mês** dispara
e-mail via SNS. Se disparar: parar e diagnosticar antes de escalar.
- **Canal de privacidade/LGPD:** domínio e caixa ainda não escolhidos.
  Configurar `PRIVACY_CONTACT_EMAIL` no ambiente da API somente quando houver
  canal real monitorado; vazio faz a UI dizer que o canal não foi publicado.
  A purga de contas roda na API diariamente às 03:17 America/Sao_Paulo e
  precisa das permissões S3 de listar versões e apagar objetos/versões do
  bucket de documentos codificadas no Terraform.

## 8. Mediums infra/deploy (adversarial 2026-12-08, M2/M3/M4/M18/M19)

- **Origin authentication (M2, code-complete, disabled until secret set):**
  set `ORIGIN_VERIFY_SECRET` (long random value) as a GitHub *environment*
  secret in `staging` (and later `production`), then deploy. The same apply
  makes CloudFront send `X-Origin-Verify` and the ALB 403 everything
  without it, so other CloudFront distributions can no longer reach the
  ALB through the shared prefix list. Empty secret = previous behavior.
  Rotate by changing the secret and redeploying (brief window where old
  CloudFront config and new ALB rule disagree is possible; do it in a
  quiet moment). **Still open:** CloudFront→ALB is cleartext HTTP until a
  real domain + ACM certificate exist; then set origin protocol
  `https-only`, add the ALB 443 listener, and only then is #37 fully done.
- **Deploy no longer destroys ECS first (M3):** the first terraform job
  reads the running API/web images from ECS and passes them back, applies
  a saved plan, and uploads the plan text as a workflow artifact
  (`tfplan-<env>-infra`). A `deploy-main` concurrency group
  (cancel-in-progress: false) serializes deploys.
- **Runtime privilege (M4, partial):** web-doctor has its own ECS execution
  role with no DB/JWT secret access; the unused reports-bucket grant was
  removed from the API task role. **Still open (live step, not done):**
  API + worker still use the RDS master user. Before pilot, create a
  runtime DB user with only the needed grants, e.g. as master:
  `CREATE USER oncotimeline_runtime LOGIN PASSWORD '<from-secrets-manager>';`
  `GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO oncotimeline_runtime;`
  `GRANT USAGE,SELECT ON ALL SEQUENCES IN SCHEMA public TO oncotimeline_runtime;`
  (Flyway migrations still need DDL — run them as master or grant DDL
  temporarily), store its password in a new Secrets Manager secret, point
  `DB_USERNAME`/worker secret at it, deploy, verify, then rotate master.
  API S3 delete stays bucket-scoped: LGPD purge must delete every version
  of a patient's documents, so it cannot be narrowed per-object in IAM.
- **IAM guard (M18):** `infra/iam/check-deploy-policy-additions.py` pins
  exact actions *and* resources per Sid; `*` only where AWS has no
  resource-level permission (account-level Bedrock retention, List/Describe).
- **Supply chain (M19):** Actions pinned by commit SHA, Docker base images
  and the CI Postgres by digest, pip packages version-pinned, ECR tags
  immutable + `force_delete=false`, deploy pushes only the commit-sha tag
  (skips if present) and fails on ECR scan CRITICAL findings. Updating a
  pin is a deliberate PR changing the SHA/digest.
