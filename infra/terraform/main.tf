# Patient Journey — composição dos módulos (Fase 0).
#
# Ordem de criação (o Terraform resolve as dependências sozinho):
#   vpc -> rds, s3, ecs, sqs-lambda -> cloudfront, alarms
# Os security groups vivem no módulo vpc para evitar dependência circular
# entre ecs (precisa do endpoint do RDS) e rds (precisa do SG da API).

module "vpc" {
  source      = "./modules/vpc"
  project     = var.project
  environment = var.environment
  vpc_cidr    = var.vpc_cidr

  # Teardown: the NAT gateway is deleted with the legacy stack; the
  # private-subnet default route then exists only via the pilot host.
  enable_nat_gateway = var.enable_legacy_stack

  # Single-host cutover: private subnets NAT via the pilot host.
  nat_network_interface_id = var.pilot_cutover ? module.single_host[0].primary_network_interface_id : ""
}

# Single-host pilot beside the current stack (default off). Instantiated
# only when explicitly enabled; production must never enable it.
module "single_host" {
  count  = var.enable_single_host_pilot ? 1 : 0
  source = "./modules/single-host"

  project                  = var.project
  environment              = var.environment
  aws_region               = var.aws_region
  vpc_id                   = module.vpc.vpc_id
  vpc_cidr                 = var.vpc_cidr
  public_subnet_id         = module.vpc.public_subnet_ids[0]
  worker_security_group_id = module.vpc.worker_security_group_id
  instance_type            = var.pilot_instance_type
  ami_id                   = var.pilot_ami_id
  db_name                  = var.db_name
  db_username              = var.db_username
  jwt_secret_arn           = module.ecs.jwt_secret_arn
  documents_bucket_arn     = module.s3.documents_bucket_arn
  documents_bucket_name    = module.s3.documents_bucket_name
  pwa_bucket_arn           = module.s3.pwa_bucket_arn
  pwa_bucket_name          = module.s3.pwa_bucket_id
  extraction_queue_url     = module.sqs_lambda.queue_url
  extraction_queue_arn     = module.sqs_lambda.queue_arn
  api_ecr_repository_arn   = module.ecs.api_ecr_repository_arn
  web_ecr_repository_arn   = module.ecs.web_ecr_repository_arn
  api_ecr_repository_url   = module.ecs.api_ecr_repository_url
  web_ecr_repository_url   = module.ecs.web_ecr_repository_url
  auth_allowed_origins     = var.documents_cors_allowed_origins
  origin_verify_secret     = var.origin_verify_secret
}

# Teardown: the RDS instance is deleted with the legacy stack (final
# snapshot kept, automated backups retained — see modules/rds/main.tf).
# The module is count-gated so production keeps its RDS untouched.
module "rds" {
  count = var.enable_legacy_stack ? 1 : 0

  source                = "./modules/rds"
  project               = var.project
  environment           = var.environment
  vpc_id                = module.vpc.vpc_id
  private_subnet_ids    = module.vpc.private_subnet_ids
  security_group_id     = module.vpc.rds_security_group_id
  db_name               = var.db_name
  db_username           = var.db_username
  instance_class        = var.db_instance_class
  backup_retention_days = var.db_backup_retention_days
  multi_az              = var.db_multi_az
  deletion_protection   = var.db_deletion_protection
}

module "s3" {
  source                         = "./modules/s3"
  project                        = var.project
  environment                    = var.environment
  documents_cors_allowed_origins = var.documents_cors_allowed_origins
}

module "ecs" {
  source      = "./modules/ecs"
  project     = var.project
  environment = var.environment
  # Teardown: ECS services/cluster + ALB are deleted with the legacy
  # stack. ECR repositories and the JWT secret stay — the pilot host
  # pulls its images from ECR and verifies JWTs with the same secret.
  enable_legacy         = var.enable_legacy_stack
  vpc_id                = module.vpc.vpc_id
  public_subnet_ids     = module.vpc.public_subnet_ids
  private_subnet_ids    = module.vpc.private_subnet_ids
  alb_security_group_id = module.vpc.alb_security_group_id
  api_security_group_id = module.vpc.api_security_group_id
  web_security_group_id = module.vpc.web_security_group_id
  api_image             = var.api_image
  origin_verify_secret  = var.origin_verify_secret
  web_image             = var.web_image
  db_host               = var.enable_legacy_stack ? module.rds[0].address : ""
  db_name               = var.db_name
  db_secret_arn         = var.enable_legacy_stack ? module.rds[0].master_secret_arn : ""
  documents_bucket_arn  = module.s3.documents_bucket_arn
  documents_bucket_name = module.s3.documents_bucket_name
  reports_bucket_arn    = module.s3.reports_bucket_arn
  reports_bucket_name   = module.s3.reports_bucket_name
  # Same exact browser origins as documents CORS: staging CloudFront today,
  # real domain before production promotion.
  auth_allowed_origins = var.documents_cors_allowed_origins
  extraction_queue_url = module.sqs_lambda.queue_url
  extraction_queue_arn = module.sqs_lambda.queue_arn
}

module "sqs_lambda" {
  source                                = "./modules/sqs-lambda"
  project                               = var.project
  environment                           = var.environment
  vpc_id                                = module.vpc.vpc_id
  private_subnet_ids                    = module.vpc.private_subnet_ids
  security_group_id                     = module.vpc.worker_security_group_id
  enable_worker                         = var.enable_worker
  worker_reserved_concurrent_executions = var.worker_reserved_concurrent_executions
  worker_zip_path                       = var.worker_zip_path
  bedrock_model_id                      = var.bedrock_model_id
  extraction_provider                   = var.extraction_provider
  gemini_model_id                       = var.gemini_model_id
  documents_bucket_arn                  = module.s3.documents_bucket_arn
  documents_bucket_name                 = module.s3.documents_bucket_name
  # Cutover: worker writes extraction results to host Postgres instead
  # of RDS. Same secret JSON shape; host SG allows 5432 from worker SG.
  # After teardown the RDS branch is dead in staging (legacy off
  # requires cutover); production keeps the RDS branch.
  db_host       = var.pilot_cutover ? module.single_host[0].private_ip : module.rds[0].address
  db_name       = var.db_name
  db_secret_arn = var.pilot_cutover ? module.single_host[0].db_secret_arn : module.rds[0].master_secret_arn
}

module "cloudfront" {
  source      = "./modules/cloudfront"
  project     = var.project
  environment = var.environment
  # Cutover: origin becomes the single host (nginx mirrors ALB routing).
  # Rollback is flipping pilot_cutover back; ALB/ECS stay up until the
  # teardown slice.
  alb_dns_name           = var.pilot_cutover ? module.single_host[0].public_dns : module.ecs.alb_dns_name
  origin_verify_secret   = var.origin_verify_secret
  pwa_bucket_id          = module.s3.pwa_bucket_id
  pwa_bucket_arn         = module.s3.pwa_bucket_arn
  pwa_bucket_domain_name = module.s3.pwa_bucket_regional_domain_name
}

module "alarms" {
  source                = "./modules/alarms"
  project               = var.project
  environment           = var.environment
  billing_threshold_usd = var.billing_alarm_threshold_usd
  alert_email           = var.alert_email
  # Teardown: ECS/ALB/RDS alarms are gone with the legacy stack. Host
  # alarms apply only where the pilot runs (staging).
  pilot_enabled        = var.enable_single_host_pilot
  host_instance_id     = var.enable_single_host_pilot ? module.single_host[0].instance_id : ""
  worker_function_name = module.sqs_lambda.worker_function_name
  extraction_dlq_name  = module.sqs_lambda.dlq_name

  providers = {
    aws         = aws
    aws.useast1 = aws.useast1
  }
}
