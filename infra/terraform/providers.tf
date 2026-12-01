provider "aws" {
  region = var.aws_region

  default_tags {
    tags = {
      Projeto    = var.project
      Ambiente   = var.environment
      Gerenciado = "terraform"
    }
  }
}

# A métrica de billing (AWS/Billing, EstimatedCharges) só é publicada em
# us-east-1. Este provider existe só para o alarme de custo do módulo alarms.
provider "aws" {
  alias  = "useast1"
  region = "us-east-1"
}
