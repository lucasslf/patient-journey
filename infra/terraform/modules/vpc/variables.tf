variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "vpc_cidr" {
  type    = string
  default = "10.0.0.0/16"
}

variable "api_port" {
  description = "Porta da API dentro do container."
  type        = number
  default     = 8080
}

variable "web_port" {
  description = "Porta da web do médico (Next.js) dentro do container."
  type        = number
  default     = 3000
}
