# Re-export root module outputs: the deploy workflow reads these
# from the environment root (terraform output in envs/<env>).

output "alb_dns_name" {
  value = module.patient_journey.alb_dns_name
}

output "cloudfront_domain_name" {
  value = module.patient_journey.cloudfront_domain_name
}

output "cloudfront_distribution_id" {
  value = module.patient_journey.cloudfront_distribution_id
}

output "api_ecr_repository_url" {
  value = module.patient_journey.api_ecr_repository_url
}

output "web_ecr_repository_url" {
  value = module.patient_journey.web_ecr_repository_url
}

output "documents_bucket_name" {
  value = module.patient_journey.documents_bucket_name
}

output "reports_bucket_name" {
  value = module.patient_journey.reports_bucket_name
}

output "pwa_bucket_name" {
  value = module.patient_journey.pwa_bucket_name
}

output "extraction_queue_url" {
  value = module.patient_journey.extraction_queue_url
}

output "extraction_dlq_url" {
  value = module.patient_journey.extraction_dlq_url
}

output "pilot_instance_id" {
  value = module.patient_journey.pilot_instance_id
}

output "pilot_public_dns" {
  value = module.patient_journey.pilot_public_dns
}
