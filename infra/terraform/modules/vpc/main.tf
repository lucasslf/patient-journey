# VPC sa-east-1: 2 AZs, subnets públicas (ALB, NAT) e privadas (ECS, RDS, Lambda).
# Piloto: 1 NAT Gateway (~$68/mês em sa-east-1 a $0.093/hora; o comentário
# antigo de ~$32 estava errado). No cutover do single-host, a rota privada
# passa a apontar para o host (NAT próprio) e o NAT Gateway é removido na
# fatia de teardown. Ver docs/single-host-pilot.md.

data "aws_availability_zones" "available" {
  state = "available"
}

locals {
  # Usa as 2 primeiras AZs disponíveis da região.
  azs = slice(data.aws_availability_zones.available.names, 0, 2)
}

resource "aws_vpc" "main" {
  cidr_block           = var.vpc_cidr
  enable_dns_hostnames = true
  enable_dns_support   = true

  tags = { Name = "${var.project}-${var.environment}-vpc" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id

  tags = { Name = "${var.project}-${var.environment}-igw" }
}

resource "aws_subnet" "public" {
  count                   = length(local.azs)
  vpc_id                  = aws_vpc.main.id
  cidr_block              = cidrsubnet(var.vpc_cidr, 8, count.index)
  availability_zone       = local.azs[count.index]
  map_public_ip_on_launch = true

  tags = { Name = "${var.project}-${var.environment}-public-${local.azs[count.index]}" }
}

resource "aws_subnet" "private" {
  count             = length(local.azs)
  vpc_id            = aws_vpc.main.id
  cidr_block        = cidrsubnet(var.vpc_cidr, 8, count.index + 10)
  availability_zone = local.azs[count.index]

  tags = { Name = "${var.project}-${var.environment}-private-${local.azs[count.index]}" }
}

# Teardown: deleted with the legacy stack (staging). The EIP goes with
# it; the pilot host has its own EIP.
resource "aws_eip" "nat" {
  count = var.enable_nat_gateway ? 1 : 0

  domain = "vpc"

  tags = { Name = "${var.project}-${var.environment}-nat-eip" }
}

resource "aws_nat_gateway" "main" {
  count = var.enable_nat_gateway ? 1 : 0

  allocation_id = aws_eip.nat[0].id
  subnet_id     = aws_subnet.public[0].id

  tags = { Name = "${var.project}-${var.environment}-nat" }

  depends_on = [aws_internet_gateway.main]
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id

  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.main.id
  }

  tags = { Name = "${var.project}-${var.environment}-public-rt" }
}

resource "aws_route_table" "private" {
  vpc_id = aws_vpc.main.id

  lifecycle {
    # Turning the legacy stack off without a host NAT route would
    # strand the private subnets (Lambda worker egress). Fail fast.
    precondition {
      condition     = var.nat_network_interface_id != "" || var.enable_nat_gateway
      error_message = "Private subnets need a default route: set nat_network_interface_id (pilot host cutover) or enable_nat_gateway."
    }
  }

  # Default: NAT gateway. Single-host cutover: route via the pilot host
  # ENI (host runs ip_forward + MASQUERADE) so the NAT gateway can be
  # deleted in the teardown slice without stranding the Lambda worker.
  dynamic "route" {
    for_each = var.nat_network_interface_id == "" && var.enable_nat_gateway ? [1] : []
    content {
      cidr_block     = "0.0.0.0/0"
      nat_gateway_id = aws_nat_gateway.main[0].id
    }
  }

  dynamic "route" {
    for_each = var.nat_network_interface_id != "" ? [1] : []
    content {
      cidr_block           = "0.0.0.0/0"
      network_interface_id = var.nat_network_interface_id
    }
  }

  tags = { Name = "${var.project}-${var.environment}-private-rt" }
}

resource "aws_route_table_association" "public" {
  count          = length(aws_subnet.public)
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

resource "aws_route_table_association" "private" {
  count          = length(aws_subnet.private)
  subnet_id      = aws_subnet.private[count.index].id
  route_table_id = aws_route_table.private.id
}

# -----------------------------------------------------------------------------
# Security groups (centralizados aqui para não criar dependência circular
# entre os módulos ecs e rds).
# -----------------------------------------------------------------------------

# Only CloudFront may reach the ALB. A public 0.0.0.0/0 rule let anyone
# bypass CloudFront, hit the API over plain HTTP, and spoof the
# CloudFront-Viewer-Address header trusted by the auth limiter.
data "aws_ec2_managed_prefix_list" "cloudfront_origin_facing" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

# Do not change the description below: it is immutable, so editing it forces
# security-group replacement, which fails while attached to the ALB.
resource "aws_security_group" "alb" {
  name        = "${var.project}-${var.environment}-alb"
  description = "ALB publico (HTTP; HTTPS quando o dominio + certificado ACM existirem)."
  vpc_id      = aws_vpc.main.id

  ingress {
    description     = "HTTP somente do CloudFront"
    from_port       = 80
    to_port         = 80
    protocol        = "tcp"
    prefix_list_ids = [data.aws_ec2_managed_prefix_list.cloudfront_origin_facing.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${var.project}-${var.environment}-alb-sg" }
}

resource "aws_security_group" "api" {
  name        = "${var.project}-${var.environment}-api"
  description = "API Fargate - so recebe do ALB."
  vpc_id      = aws_vpc.main.id

  ingress {
    description     = "API a partir do ALB"
    from_port       = var.api_port
    to_port         = var.api_port
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${var.project}-${var.environment}-api-sg" }
}

resource "aws_security_group" "web" {
  name        = "${var.project}-${var.environment}-web"
  description = "Web do medico (Next.js SSR) - so recebe do ALB."
  vpc_id      = aws_vpc.main.id

  ingress {
    description     = "Next.js a partir do ALB"
    from_port       = var.web_port
    to_port         = var.web_port
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${var.project}-${var.environment}-web-sg" }
}

resource "aws_security_group" "rds" {
  name        = "${var.project}-${var.environment}-rds"
  description = "RDS PostgreSQL - so API e worker Lambda."
  vpc_id      = aws_vpc.main.id

  ingress {
    description     = "PostgreSQL a partir da API"
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [aws_security_group.api.id]
  }

  ingress {
    description     = "PostgreSQL a partir do worker Lambda"
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [aws_security_group.worker.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${var.project}-${var.environment}-rds-sg" }
}

resource "aws_security_group" "worker" {
  name        = "${var.project}-${var.environment}-worker"
  description = "Worker Lambda de extracao (dentro da VPC para alcancar o RDS)."
  vpc_id      = aws_vpc.main.id

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${var.project}-${var.environment}-worker-sg" }
}
