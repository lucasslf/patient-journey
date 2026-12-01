# Staging — espelho enxuto da produção, mesma região (sa-east-1).
# O piloto roda em production; staging existe para validar deploys antes.
#
# Backend remoto: o bucket de state e a tabela de lock precisam existir
# antes do primeiro `terraform init`. Ver docs/deploy.md (bootstrap).

terraform {
  required_version = ">= 1.9"

  backend "s3" {
    bucket         = "oncotimeline-terraform-state" # TROCAR: criar o bucket antes (ver docs/deploy.md).
    key            = "staging/terraform.tfstate"
    region         = "sa-east-1"
    dynamodb_table = "oncotimeline-terraform-lock"
    encrypt        = true
  }
}

module "patient_journey" {
  source = "../.."

  environment = "staging"

  # Staging pode rodar com proteção de exclusão desligada.
  db_deletion_protection = false
}
