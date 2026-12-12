variable "project" {
  description = "Nome do projeto (prefixo de recursos e tags)."
  type        = string
  default     = "oncotimeline"
}

variable "environment" {
  description = "Ambiente: staging ou production. O piloto roda em production."
  type        = string

  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment deve ser staging ou production."
  }
}

variable "aws_region" {
  description = "Região AWS. Dados em repouso só em sa-east-1 (LGPD)."
  type        = string
  default     = "sa-east-1"
}

variable "vpc_cidr" {
  description = "CIDR da VPC."
  type        = string
  default     = "10.0.0.0/16"
}

variable "db_instance_class" {
  description = "Classe da instância RDS (piloto: a menor paga, sem free tier)."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_name" {
  description = "Nome do banco de dados."
  type        = string
  default     = "oncotimeline"
}

variable "db_username" {
  description = "Usuário master do RDS (a senha é gerada e guardada no Secrets Manager)."
  type        = string
  default     = "oncotimeline_app"
}

variable "db_backup_retention_days" {
  description = "Retenção de snapshots automáticos do RDS, em dias (M20: 14 no piloto)."
  type        = number
  default     = 14

  validation {
    condition     = var.db_backup_retention_days >= 7 && var.db_backup_retention_days <= 35
    error_message = "db_backup_retention_days deve ficar entre 7 e 35."
  }
}

variable "db_multi_az" {
  description = "RDS Multi-AZ. Default false por custo no piloto; ligar em production é decisão explícita do dono (ver docs/backup-restore.md)."
  type        = bool
  default     = false
}

variable "db_deletion_protection" {
  description = "Trava contra exclusão acidental do RDS (ligar em production)."
  type        = bool
  default     = false
}

variable "api_image" {
  description = "Imagem da API no ECR (ex.: 123456789012.dkr.ecr.sa-east-1.amazonaws.com/oncotimeline-production-api:latest). Vazio = serviço da API não é criado (o CI informa a imagem no deploy)."
  type        = string
  default     = ""
}

variable "web_image" {
  description = "Imagem da web do médico no ECR. Vazio = serviço não é criado (o CI constrói e publica a imagem antes do apply)."
  type        = string
  default     = ""
}

variable "enable_worker" {
  description = "Cria a função Lambda do worker de extração (Java 21 + Bedrock). Staging liga; produção fica desligado até aprovação explícita."
  type        = bool
  default     = false
}

variable "worker_reserved_concurrent_executions" {
  description = "Reserved concurrency cap for the extraction worker (cost/abuse cap on per-upload Bedrock spend). Null (default) = no reservation: reserving requires the account concurrency limit to leave at least 10 unreserved, which the current low account limit cannot satisfy (staging deploy failed with reserved=5). Set e.g. 5 only after raising the account Lambda concurrency limit."
  type        = number
  default     = null

  validation {
    condition     = coalesce(var.worker_reserved_concurrent_executions, 1) > 0
    error_message = "worker_reserved_concurrent_executions must be null (disabled) or a positive number."
  }
}

variable "worker_zip_path" {
  description = "Caminho do .zip do handler Lambda (apps/worker/dist/worker.zip, gerado por mvn package em apps/). Obrigatório quando enable_worker = true."
  type        = string
  default     = ""
}

variable "bedrock_model_id" {
  description = "Inference profile do Bedrock chamado pelo worker (global: a inferência pode sair do Brasil; dados em repouso ficam em sa-east-1)."
  type        = string
  default     = "global.anthropic.claude-sonnet-5-5"
}

variable "extraction_provider" {
  description = "Model provider for extraction: gemini (pilot default) or bedrock."
  type        = string
  default     = "gemini"
}

variable "gemini_model_id" {
  description = "Gemini Flash model id for extraction when extraction_provider = gemini."
  type        = string
  default     = "gemini-3.8-flash"
}

variable "billing_alarm_threshold_usd" {
  description = "Alarme de custo mensal em USD (plano técnico §2: $60/mês desde o dia um)."
  type        = number
  default     = 60
}

variable "alert_email" {
  description = "E-mail que recebe os alarmes (billing, ECS, RDS, ALB). Vazio = tópico SNS sem assinatura; o usuário deve assinar depois."
  type        = string
  default     = ""
}

variable "documents_cors_allowed_origins" {
  description = "Exact HTTPS browser origins allowed to use presigned document URLs. Empty disables bucket CORS; wildcard origins are rejected."
  type        = list(string)
  default     = []

  validation {
    condition = alltrue([
      for origin in var.documents_cors_allowed_origins :
      can(regex("^https://[A-Za-z0-9.-]+(:[0-9]+)?$", origin))
    ])
    error_message = "Each documents CORS origin must be an exact https://host[:port] origin without wildcard or path."
  }
}

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; ALB rejects requests without it. Empty disables (staging-safe until secret is set in the GitHub environment)."
  type        = string
  default     = ""
  sensitive   = true
}

variable "enable_single_host_pilot" {
  description = "Stand up the single-host pilot (EC2 + host Postgres) beside the current stack. Default false: merging changes nothing until explicitly enabled (staging only; production must stay false)."
  type        = bool
  default     = false
}

variable "pilot_cutover" {
  description = "Cut traffic over to the single host: CloudFront origin, extraction worker DB, and private-subnet NAT route. Requires enable_single_host_pilot and a completed DB migration (docs/single-host-pilot.md). Rollback = set false and re-apply."
  type        = bool
  default     = false

  validation {
    condition     = !var.pilot_cutover || var.enable_single_host_pilot
    error_message = "pilot_cutover requires enable_single_host_pilot = true."
  }
}

variable "pilot_instance_type" {
  description = "Single-host pilot instance type (arm64)."
  type        = string
  default     = "t4g.medium"
}

variable "pilot_ami_id" {
  description = "Pin the pilot host AMI after first apply. Empty = latest AL2023 arm64."
  type        = string
  default     = ""
}

variable "enable_legacy_stack" {
  description = "Legacy ECS/ALB/RDS/NAT stack. Staging sets false after the single-host cutover (teardown, docs/single-host-pilot.md); production keeps true — its ideal stack is the launch shape, and the pilot never runs there. Turning this off requires pilot_cutover = true, otherwise the private subnets lose their default route and the worker loses its database."
  type        = bool
  default     = true
}
