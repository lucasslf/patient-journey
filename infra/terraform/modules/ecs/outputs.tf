output "alb_dns_name" {
  description = "DNS do ALB (origem do CloudFront quando o legacy stack existe; vazio após o teardown do single-host)."
  value       = var.enable_legacy ? aws_lb.main[0].dns_name : ""
}

output "alb_arn" {
  value = var.enable_legacy ? aws_lb.main[0].arn : ""
}

output "alb_arn_suffix" {
  value = var.enable_legacy ? aws_lb.main[0].arn_suffix : ""
}

output "cluster_name" {
  value = var.enable_legacy ? aws_ecs_cluster.main[0].name : ""
}

output "api_service_name" {
  description = "Vazio enquanto a API não tiver imagem (aguardando a linguagem)."
  value       = var.enable_legacy && var.api_image != "" ? aws_ecs_service.api[0].name : ""
}

output "web_service_name" {
  value = var.enable_legacy && var.web_image != "" ? aws_ecs_service.web[0].name : ""
}

output "api_ecr_repository_url" {
  value = aws_ecr_repository.api.repository_url
}

output "web_ecr_repository_url" {
  value = aws_ecr_repository.web.repository_url
}

output "jwt_secret_arn" {
  value     = aws_secretsmanager_secret.jwt.arn
  sensitive = true
}

output "api_ecr_repository_arn" {
  value = aws_ecr_repository.api.arn
}

output "web_ecr_repository_arn" {
  value = aws_ecr_repository.web.arn
}
