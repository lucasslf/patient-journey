# Staging — espelho enxuto da produção, mesma região (sa-east-1).
# O piloto roda em production; staging existe para validar deploys antes.
#
# Backend remoto: o bucket de state e a tabela de lock precisam existir
# antes do primeiro `terraform init`. Ver docs/deploy.md (bootstrap).

terraform {
  required_version = ">= 1.9"

  backend "s3" {
    bucket         = "oncotimeline-terraform-state" # TROCAR: criar o bucket antes (ver docs/deploy.md).
    key            = "staging/terraform.tfstate"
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

variable "enable_single_host_pilot" {
  description = "Stand up single-host pilot beside staging. Set via TF_VAR from the GitHub staging environment variable; default off."
  type        = bool
  default     = false
}

variable "pilot_cutover" {
  description = "Cut CloudFront/worker/NAT over to the single host (docs/single-host-pilot.md). Default off."
  type        = bool
  default     = false
}

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; ALB rejects requests without it. Empty disables (staging-safe until secret is set in the GitHub environment)."
  type        = string
  default     = ""
  sensitive   = true
}

module "patient_journey" {
  source = "../.."

  environment              = "staging"
  enable_single_host_pilot = var.enable_single_host_pilot
  pilot_cutover            = var.pilot_cutover
  # Pinned 2026-12-20: unpinned, a new AL2023 release replaced the host
  # during an unrelated apply (PR #90 deploy) and took the pilot down
  # until the fresh host was deployed to. AMI upgrades are deliberate:
  # bump this ID in its own PR, in a quiet window, and verify the host
  # deploy + /api/health after apply (docs/single-host-pilot.md).
  pilot_ami_id = "ami-00744b172436b95a2"
  # Teardown (2026-12-12, user go-ahead): cutover to the single host is
  # done and soaked, so the ECS/ALB/RDS/NAT stack is deleted on apply.
  # Requires pilot_cutover = true (repo variable) — without the host
  # NAT route the private subnets would lose their default route.
  enable_legacy_stack  = false
  alert_email          = var.alert_email
  api_image            = var.api_image
  origin_verify_secret = var.origin_verify_secret
  web_image            = var.web_image

  # Staging pode rodar com proteção de exclusão desligada.
  db_deletion_protection = false

  # Exact staging CloudFront origin for presigned browser PUT/GET.
  documents_cors_allowed_origins = ["https://d1r4unb7nk1677.cloudfront.net"]

  # Worker de extração ligado só em staging nesta fatia (produção continua
  # desligado). O zip é gerado pelo CI (mvn package em apps/) antes do apply.
  enable_worker   = true
  worker_zip_path = abspath("${path.module}/../../../../apps/worker/dist/worker.zip")
}
