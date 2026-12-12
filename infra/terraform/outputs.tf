output "alb_dns_name" {
  description = "DNS do ALB (origem do CloudFront; a API e a web do médico passam por aqui). Vazio após o teardown do single-host."
  value       = module.ecs.alb_dns_name
}

output "cloudfront_domain_name" {
  description = "Domínio do CloudFront — ponto de entrada público do piloto."
  value       = module.cloudfront.distribution_domain_name
}

output "cloudfront_distribution_id" {
  description = "ID da distribuição (usado pelo CI para invalidar o cache)."
  value       = module.cloudfront.distribution_id
}

output "api_ecr_repository_url" {
  description = "Repositório ECR da API (o CI publica a imagem aqui)."
  value       = module.ecs.api_ecr_repository_url
}

output "web_ecr_repository_url" {
  description = "Repositório ECR da web do médico (o CI publica a imagem aqui)."
  value       = module.ecs.web_ecr_repository_url
}

output "db_endpoint" {
  description = "Endpoint do RDS PostgreSQL. Vazio após o teardown do single-host (o banco passa a ser o Postgres no host)."
  value       = var.enable_legacy_stack ? module.rds[0].endpoint : ""
  sensitive   = true
}

output "db_master_secret_arn" {
  description = "ARN do segredo com a senha master do RDS (Secrets Manager). Vazio após o teardown; o segredo em si é destruído com o módulo RDS — a senha do Postgres do host vive no segredo do piloto."
  value       = var.enable_legacy_stack ? module.rds[0].master_secret_arn : ""
  sensitive   = true
}

output "documents_bucket_name" {
  description = "Bucket S3 dos documentos originais."
  value       = module.s3.documents_bucket_name
}

output "reports_bucket_name" {
  description = "Bucket S3 dos PDFs de relatório."
  value       = module.s3.reports_bucket_name
}

output "pwa_bucket_name" {
  description = "Bucket S3 do app do paciente (export estático)."
  value       = module.s3.pwa_bucket_id
}

output "extraction_queue_url" {
  description = "Fila SQS de extração (a API envia; o worker Lambda consome)."
  value       = module.sqs_lambda.queue_url
}

output "extraction_dlq_url" {
  description = "Dead-letter queue da extração."
  value       = module.sqs_lambda.dlq_url
}

output "pilot_instance_id" {
  description = "Single-host pilot instance id (empty when disabled; deploy workflow SSM target)."
  value       = var.enable_single_host_pilot ? module.single_host[0].instance_id : ""
}

output "pilot_public_dns" {
  description = "Single-host pilot public DNS (empty when disabled)."
  value       = var.enable_single_host_pilot ? module.single_host[0].public_dns : ""
}

output "pilot_backup_bucket_name" {
  description = "Pilot Postgres backup bucket (empty when disabled)."
  value       = var.enable_single_host_pilot ? module.single_host[0].backup_bucket_name : ""
}
