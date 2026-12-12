variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "enable_legacy" {
  description = "Create the ECS cluster/services, ALB and their IAM/log resources. False after the single-host teardown (staging): ECR repositories and the JWT secret stay, since the pilot host pulls images from ECR and verifies JWTs with the same secret."
  type        = bool
  default     = true
}

variable "aws_region" {
  type    = string
  default = "sa-east-1"
}

variable "vpc_id" {
  type = string
}

variable "public_subnet_ids" {
  type = list(string)
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "alb_security_group_id" {
  type = string
}

variable "api_security_group_id" {
  type = string
}

variable "web_security_group_id" {
  type = string
}

variable "api_image" {
  description = "Imagem da API. Vazio = serviço não criado."
  type        = string
  default     = ""
}

variable "web_image" {
  description = "Imagem da web do médico. Vazio = serviço não criado."
  type        = string
  default     = ""
}

variable "api_port" {
  type    = number
  default = 8080
}

variable "web_port" {
  type    = number
  default = 3000
}

variable "db_host" {
  description = "Host do RDS (sem porta)."
  type        = string
}

variable "db_name" {
  type = string
}

variable "db_secret_arn" {
  description = "ARN do segredo com a senha master do RDS."
  type        = string
}

variable "documents_bucket_arn" {
  type = string
}

variable "documents_bucket_name" {
  type = string
}

variable "reports_bucket_arn" {
  type = string
}

variable "reports_bucket_name" {
  type = string
}

variable "extraction_queue_url" {
  type = string
}

variable "extraction_queue_arn" {
  type = string
}

variable "auth_allowed_origins" {
  description = "Exact browser origins allowed on cookie-authenticated auth endpoints (CSRF guard). Empty fails closed."
  type        = list(string)
  default     = []
}

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; ALB rejects requests without it. Empty disables (staging-safe until secret is set in the GitHub environment)."
  type        = string
  default     = ""
  sensitive   = true
}
