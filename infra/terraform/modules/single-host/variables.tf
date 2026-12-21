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

variable "public_subnet_id" {
  description = "Public subnet for the pilot host (first AZ; same AZ the NAT gateway uses today)."
  type        = string
}

variable "worker_security_group_id" {
  description = "Extraction Lambda SG; only source allowed to reach host Postgres on 5432 and to transit the host NAT on 443."
  type        = string
}

variable "instance_type" {
  description = "Pilot host size. t4g.medium (arm64, 4 GiB): API heap + doctor web + Postgres + proxy on one host."
  type        = string
  default     = "t4g.medium"
}

variable "ami_id" {
  description = "Optional pin (standard AL2023 arm64 only, never minimal: no SSM agent). Empty = latest standard AL2023 arm64; an AMI change replaces the host, data volume reattaches."
  type        = string
  default     = ""
}

variable "db_name" {
  type = string
}

variable "db_username" {
  type = string
}

variable "jwt_secret_arn" {
  description = "Existing JWT secret (ecs module) so sessions survive the cutover."
  type        = string
}

variable "documents_bucket_arn" {
  type = string
}

variable "documents_bucket_name" {
  type = string
}

variable "pwa_bucket_arn" {
  type = string
}

variable "pwa_bucket_name" {
  type = string
}

variable "extraction_queue_url" {
  type = string
}

variable "extraction_queue_arn" {
  type = string
}

variable "api_ecr_repository_arn" {
  type = string
}

variable "web_ecr_repository_arn" {
  type = string
}

variable "api_ecr_repository_url" {
  type = string
}

variable "web_ecr_repository_url" {
  type = string
}

variable "auth_allowed_origins" {
  description = "Exact browser origins for cookie-auth CSRF guard (same list as ECS API)."
  type        = list(string)
  default     = []
}

variable "origin_verify_secret" {
  description = "Shared secret CloudFront sends as X-Origin-Verify; host nginx rejects requests without it when set."
  type        = string
  default     = ""
  sensitive   = true
}

variable "data_volume_size_gb" {
  description = "Separate encrypted EBS volume for Postgres data."
  type        = number
  default     = 20
}

variable "backup_retention_days" {
  description = "Daily pg_dump retention in the backup bucket (lifecycle + Object Lock governance)."
  type        = number
  default     = 35
}

variable "vpc_cidr" {
  description = "VPC CIDR allowed to transit the host NAT after cutover."
  type        = string
}
