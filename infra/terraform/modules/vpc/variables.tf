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
  description = "When set (single-host pilot cutover), private subnets route 0.0.0.0/0 via this ENI (host NAT) instead of the NAT gateway. Empty = NAT gateway (legacy behavior)."
  type        = string
  default     = ""
}

variable "enable_nat_gateway" {
  description = "Create the NAT gateway + its EIP. False after the single-host teardown (private subnets then route via the pilot host ENI); the route table precondition below fails the plan if neither route exists."
  type        = bool
  default     = true
}
