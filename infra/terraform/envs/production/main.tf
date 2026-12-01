# Production — onde roda o piloto (5 médicos × 5 pacientes).
# Região sa-east-1; infra paga e próxima da de produção desde o dia um.
#
# Backend remoto: o bucket de state e a tabela de lock precisam existir
# antes do primeiro `terraform init`. Ver docs/deploy.md (bootstrap).

terraform {
  required_version = ">= 1.9"

  backend "s3" {
    bucket         = "oncotimeline-terraform-state" # TROCAR: criar o bucket antes (ver docs/deploy.md).
    key            = "production/terraform.tfstate"
    region         = "sa-east-1"
    dynamodb_table = "oncotimeline-terraform-lock"
    encrypt        = true
  }
}

module "patient_journey" {
  source = "../.."

  environment = "production"

  # Produção: trava contra exclusão acidental do banco.
  db_deletion_protection = true
}
