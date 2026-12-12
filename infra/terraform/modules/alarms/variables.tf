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

variable "pilot_enabled" {
  description = "Single-host pilot is running in this environment; enables the host + backup alarms."
  type        = bool
  default     = false
}

variable "host_instance_id" {
  description = "Pilot host EC2 instance id. Empty when the pilot is off."
  type        = string
  default     = ""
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
