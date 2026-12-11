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

variable "nat_network_interface_id" {
  description = "When set (single-host pilot cutover), private subnets route 0.0.0.0/0 via this ENI (host NAT) instead of the NAT gateway. Empty = NAT gateway (current behavior). The NAT gateway resource is kept until the teardown slice deletes it."
  type        = string
  default     = ""
}
