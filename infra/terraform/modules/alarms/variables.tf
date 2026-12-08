variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "billing_threshold_usd" {
  type = number
}

variable "alert_email" {
  description = "E-mail dos alarmes. Vazio = sem assinatura (assinar depois)."
  type        = string
  default     = ""
}

variable "ecs_cluster_name" {
  type = string
}

variable "api_service_name" {
  description = "Vazio enquanto o serviço da API não existir."
  type        = string
  default     = ""
}

variable "web_service_name" {
  description = "Vazio enquanto o serviço da web não existir."
  type        = string
  default     = ""
}

variable "db_instance_id" {
  type = string
}

variable "alb_arn_suffix" {
  type = string
}

variable "worker_function_name" {
  description = "Vazio enquanto o worker não estiver ativado."
  type        = string
  default     = ""
}

variable "extraction_dlq_name" {
  type    = string
  default = ""
}
