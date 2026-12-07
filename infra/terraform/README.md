# Infraestrutura — Terraform (Fase 0)

**Ferramenta escolhida: Terraform (HCL).** Motivo: a fundação é independente
de linguagem — o backend ainda não tem linguagem definida, e o CDK exigiria
escolher uma (TypeScript, Python...) antes da decisão do usuário. Terraform é
declarativo, não acopla a infra a nenhuma linguagem de programação e é o
padrão mais comum para este desenho. Uma só ferramenta para toda a infra.

## Layout

```
infra/terraform/
├── versions.tf / providers.tf / variables.tf / main.tf / outputs.tf  # módulo raiz
├── modules/
│   ├── vpc/         # VPC, subnets, NAT (1 no piloto), security groups
│   ├── rds/         # PostgreSQL 16 single-AZ, criptografado, senha no Secrets Manager
│   ├── s3/          # buckets documents, reports e pwa (versionados, SSE)
│   ├── ecs/         # cluster Fargate, ALB, ECR, IAM, segredo JWT
│   ├── sqs-lambda/  # fila de extração + DLQ + worker Lambda (Java 21 + Bedrock)
│   ├── cloudfront/  # distribuição: PWA (/) + médico (/medico/*) + API (/api/*)
│   └── alarms/      # billing $60/mês (us-east-1) + ECS/RDS/ALB via SNS
└── envs/
    ├── staging/     # instancia o módulo raiz (backend S3 separado)
    └── production/  # idem; piloto roda aqui; deletion_protection ligado
```

## O que existe desde o primeiro `apply`

VPC, RDS, S3, ALB, ECR, filas, CloudFront e alarmes. Os **serviços ECS** só
são criados quando a imagem existe (`api_image` / `web_image`): a API
(Java 21 + Spring Boot) e a web do médico são publicadas pelo CI. O **worker
Lambda** só é criado com `enable_worker = true` (ligado em staging;
produção desligado até aprovação).

## Comandos

```bash
cd infra/terraform/envs/staging   # ou production
terraform init
terraform plan
terraform apply
```

Validação sem credenciais AWS (o que o CI faz em todo PR):

```bash
terraform fmt -check -recursive
terraform init -backend=false
terraform validate
```

## Bootstrap (uma vez, antes do primeiro `init`)

O state remoto usa um bucket S3 + tabela DynamoDB de lock. Criar antes (ver
`docs/deploy.md` para os comandos exatos e tudo que o usuário precisa
fornecer: conta AWS, credenciais, e-mail de alertas, domínio).

## Custos do piloto (ordem de grandeza, sa-east-1)

Fargate 2× (0.25 vCPU/0.5 GB) + RDS db.t4g.micro + NAT Gateway + ALB +
CloudFront + S3 + SQS/Lambda — dentro do envelope de $25–60/mês do plano,
com o alarme de $60/mês ligado desde o dia um. O NAT Gateway (~$32/mês) é o
maior item fixo; a escolha de 1 NAT em vez de 1 por AZ está registrada em
`docs/decisions.md`.
