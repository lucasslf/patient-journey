variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "aws_region" {
  type    = string
  default = "sa-east-1"
}

variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "security_group_id" {
  description = "SG do worker (criado no módulo vpc)."
  type        = string
}

variable "enable_worker" {
  description = "Cria a função Lambda do worker de extração. Ligado só em staging nesta fatia; produção continua desligado até aprovação."
  type        = bool
  default     = false
}

variable "worker_zip_path" {
  description = "Caminho do .zip do handler (apps/worker/dist/worker.zip)."
  type        = string
  default     = ""
}

variable "worker_runtime" {
  description = "Runtime Lambda do handler (decisão 2026-12-07: Java 21, handler puro sem Spring)."
  type        = string
  default     = "java21"
}

variable "worker_handler" {
  description = "Handler Lambda (classe Java do worker)."
  type        = string
  default     = "br.com.oncotimeline.worker.ExtractionHandler"
}

variable "bedrock_model_id" {
  description = "Inference profile do Bedrock chamado pelo worker. De sa-east-1, o Claude Sonnet 5.5 só existe no profile global (a inferência pode sair do Brasil; ver docs/decisions.md)."
  type        = string
  default     = "global.anthropic.claude-sonnet-5-5"
}

variable "bedrock_foundation_model_id" {
  description = "ID do foundation model por trás do inference profile (para o escopo IAM)."
  type        = string
  default     = "anthropic.claude-sonnet-5-5"
}

variable "documents_bucket_arn" {
  type = string
}

variable "documents_bucket_name" {
  type = string
}

variable "db_host" {
  description = "Host do RDS (sem porta)."
  type        = string
}

variable "db_name" {
  type = string
}

variable "db_secret_arn" {
  type = string
}
