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

variable "worker_reserved_concurrent_executions" {
  description = "Reserved concurrency cap for the extraction worker (cost/abuse cap on per-upload Bedrock spend). Null (default) = no reservation: reserving requires the account concurrency limit to leave at least 10 unreserved, which the current low account limit cannot satisfy (staging deploy failed with reserved=5). Set e.g. 5 only after raising the account Lambda concurrency limit."
  type        = number
  default     = null

  validation {
    condition     = coalesce(var.worker_reserved_concurrent_executions, 1) > 0
    error_message = "worker_reserved_concurrent_executions must be null (disabled) or a positive number."
  }
}

variable "extraction_provider" {
  description = "Model provider for extraction: gemini (pilot default, direct Gemini Flash API) or bedrock (kept for later; account quota is currently zero)."
  type        = string
  default     = "gemini"

  validation {
    condition     = contains(["gemini", "bedrock"], var.extraction_provider)
    error_message = "extraction_provider must be gemini or bedrock."
  }
}

variable "gemini_model_id" {
  description = "Gemini Flash model id called by the worker when extraction_provider = gemini."
  type        = string
  default     = "gemini-3.8-flash"
}
