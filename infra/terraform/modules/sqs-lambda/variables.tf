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
  description = "Cria a função Lambda. False até o handler existir."
  type        = bool
  default     = false
}

variable "worker_zip_path" {
  description = "Caminho do .zip do handler (apps/worker/dist/worker.zip)."
  type        = string
  default     = ""
}

variable "worker_runtime" {
  description = "Runtime Lambda do handler (a decidir na Fase 4)."
  type        = string
  default     = ""
}

variable "worker_handler" {
  description = "Handler Lambda (ex.: index.handler). Acompanha a linguagem."
  type        = string
  default     = ""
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
