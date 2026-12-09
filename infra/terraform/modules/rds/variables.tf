variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "security_group_id" {
  description = "SG do RDS (criado no módulo vpc)."
  type        = string
}

variable "db_name" {
  type = string
}

variable "db_username" {
  type = string
}

variable "instance_class" {
  type = string
}

variable "backup_retention_days" {
  type = number

  validation {
    condition     = var.backup_retention_days >= 7 && var.backup_retention_days <= 35
    error_message = "backup_retention_days deve ficar entre 7 e 35."
  }
}

variable "multi_az" {
  type    = bool
  default = false
}

variable "deletion_protection" {
  type = bool
}
