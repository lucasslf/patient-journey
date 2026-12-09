# Production — onde roda o piloto (5 médicos × 5 pacientes).
# Região sa-east-1; infra paga e próxima da de produção desde o dia um.
#
# Backend remoto: o bucket de state e a tabela de lock precisam existir
# antes do primeiro `terraform init`. Ver docs/deploy.md (bootstrap).

terraform {
  required_version = ">= 1.9"

  backend "s3" {
    bucket         = "oncotimeline-terraform-state" # TROCAR: criar o bucket antes (ver docs/deploy.md).
    key            = "production/terraform.tfstate"
    region         = "sa-east-1"
    dynamodb_table = "oncotimeline-terraform-lock"
    encrypt        = true
  }
}

variable "alert_email" {
  description = "E-mail que recebe os alarmes (billing, ECS, RDS, ALB)."
  type        = string
  default     = ""
}

variable "api_image" {
  description = "Imagem da API no ECR. Vazio = serviço da API não é criado."
  type        = string
  default     = ""
}

variable "web_image" {
  description = "Imagem da web do médico no ECR. Vazio = serviço não é criado."
  type        = string
  default     = ""
}

variable "documents_cors_allowed_origins" {
  description = "Exact HTTPS production origin(s) for presigned document URLs. Empty until the real domain/CloudFront origin is chosen; wildcard is rejected."
  type        = list(string)
  default     = []
}

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; ALB rejects requests without it. Empty disables (staging-safe until secret is set in the GitHub environment)."
  type        = string
  default     = ""
  sensitive   = true
}

module "patient_journey" {
  source = "../.."

  environment          = "production"
  alert_email          = var.alert_email
  api_image            = var.api_image
  origin_verify_secret = var.origin_verify_secret
  web_image            = var.web_image

  documents_cors_allowed_origins = var.documents_cors_allowed_origins

  # Produção: trava contra exclusão acidental do banco.
  db_deletion_protection = true

  # Worker de extração desligado em produção até aprovação explícita
  # (staging valida primeiro). Não ligar sem revisar docs/decisions.md.
  enable_worker = false
}
