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

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; ALB rejects requests without it. Empty disables (staging-safe until secret is set in the GitHub environment)."
  type        = string
  default     = ""
  sensitive   = true
}
