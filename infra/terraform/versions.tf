# Patient Journey — Terraform raiz
# Região única: sa-east-1 (São Paulo). O alarme de billing usa um provider
# aliado em us-east-1 porque a métrica AWS/Billing só existe lá.

terraform {
  required_version = ">= 1.9"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.0"
    }
  }
}
