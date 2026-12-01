variable "project" {
  type = string
}

variable "environment" {
  type = string
}

variable "alb_dns_name" {
  type = string
}

variable "pwa_bucket_id" {
  type = string
}

variable "pwa_bucket_arn" {
  type = string
}

variable "pwa_bucket_domain_name" {
  description = "Domínio regional do bucket do PWA (bucket_regional_domain_name)."
  type        = string
}
