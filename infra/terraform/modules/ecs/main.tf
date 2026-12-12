# ECS Fargate — API REST (quando a imagem existir) + web do médico (Next.js SSR).
# Piloto: 0.25 vCPU / 0.5 GB por tarefa, 1 tarefa por serviço.
# Os serviços só são criados quando a imagem correspondente é informada
# (api_image / web_image). A API é Java 21 + Spring Boot; a web do médico
# é Next.js. Ambas são construídas pelo CI e publicadas no ECR daqui.

# -----------------------------------------------------------------------------
# ECR
# -----------------------------------------------------------------------------
resource "aws_ecr_repository" "api" {
  name                 = "${var.project}-${var.environment}-api"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecr_repository" "web" {
  name                 = "${var.project}-${var.environment}-web-doctor"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecr_lifecycle_policy" "api" {
  repository = aws_ecr_repository.api.name

  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Manter as 20 imagens mais recentes (amd64 ECS + arm64 single-host)"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = 20
      }
      action = { type = "expire" }
    }]
  })
}

resource "aws_ecr_lifecycle_policy" "web" {
  repository = aws_ecr_repository.web.name

  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Manter as 20 imagens mais recentes (amd64 ECS + arm64 single-host)"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = 20
      }
      action = { type = "expire" }
    }]
  })
}

# -----------------------------------------------------------------------------
# Cluster
# -----------------------------------------------------------------------------
resource "aws_ecs_cluster" "main" {
  count = var.enable_legacy ? 1 : 0

  name = "${var.project}-${var.environment}"

  setting {
    name  = "containerInsights"
    value = "disabled" # Piloto: métricas básicas do ECS já cobrem o necessário.
  }
}

# -----------------------------------------------------------------------------
# Segredo de assinatura do JWT (gerado aqui; nunca em variável ou repositório)
# -----------------------------------------------------------------------------
resource "random_password" "jwt_secret" {
  length  = 64
  special = false
}

resource "aws_secretsmanager_secret" "jwt" {
  name                    = "${var.project}-${var.environment}-jwt-secret"
  description             = "Segredo de assinatura dos JWTs (${var.project}/${var.environment})."
  recovery_window_in_days = 30
}

resource "aws_secretsmanager_secret_version" "jwt" {
  secret_id     = aws_secretsmanager_secret.jwt.id
  secret_string = random_password.jwt_secret.result
}

# -----------------------------------------------------------------------------
# IAM
# -----------------------------------------------------------------------------
resource "aws_iam_role" "execution" {
  count = var.enable_legacy ? 1 : 0

  name = "${var.project}-${var.environment}-ecs-execution"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "execution" {
  count = var.enable_legacy ? 1 : 0

  role       = aws_iam_role.execution[0].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution_secrets" {
  count = var.enable_legacy ? 1 : 0

  name = "read-secrets"
  role = aws_iam_role.execution[0].id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action   = ["secretsmanager:GetSecretValue"]
      Effect   = "Allow"
      Resource = [var.db_secret_arn, aws_secretsmanager_secret.jwt.arn]
    }]
  })
}

# Web execution role: pulls image + logs only. It must NOT read DB/JWT
# secrets (only the API task definition references them).
resource "aws_iam_role" "web_execution" {
  count = var.enable_legacy ? 1 : 0

  name = "${var.project}-${var.environment}-web-execution"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
    }]
  })
}
resource "aws_iam_role_policy_attachment" "web_execution" {
  count = var.enable_legacy ? 1 : 0

  role       = aws_iam_role.web_execution[0].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role" "api_task" {
  count = var.enable_legacy ? 1 : 0

  name = "${var.project}-${var.environment}-api-task"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy" "api_task" {
  count = var.enable_legacy ? 1 : 0

  name = "api-access"
  role = aws_iam_role.api_task[0].id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      # GetObjectVersion: download URLs are presigned for a specific
      # object version, so S3 authorizes them as GetObjectVersion.
      {
        Sid      = "S3Documentos"
        Action   = ["s3:GetObject", "s3:GetObjectVersion", "s3:PutObject"]
        Effect   = "Allow"
        Resource = ["${var.documents_bucket_arn}/*"]
      },
      {
        Sid      = "S3PurgaDocumentos"
        Action   = ["s3:DeleteObject", "s3:DeleteObjectVersion"]
        Effect   = "Allow"
        Resource = ["${var.documents_bucket_arn}/*"]
      },
      {
        Sid      = "S3ListarVersoesDocumentos"
        Action   = ["s3:ListBucketVersions"]
        Effect   = "Allow"
        Resource = [var.documents_bucket_arn]
      },
      {
        Sid      = "SQSEnvioExtracao"
        Action   = ["sqs:SendMessage", "sqs:GetQueueUrl", "sqs:GetQueueAttributes"]
        Effect   = "Allow"
        Resource = [var.extraction_queue_arn]
      }
    ]
  })
}

resource "aws_iam_role" "web_task" {
  count = var.enable_legacy ? 1 : 0

  name = "${var.project}-${var.environment}-web-task"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
    }]
  })
}

# -----------------------------------------------------------------------------
# Logs
# -----------------------------------------------------------------------------
resource "aws_cloudwatch_log_group" "api" {
  count = var.enable_legacy ? 1 : 0

  name              = "/ecs/${var.project}-${var.environment}-api"
  retention_in_days = 30
}

resource "aws_cloudwatch_log_group" "web" {
  count = var.enable_legacy ? 1 : 0

  name              = "/ecs/${var.project}-${var.environment}-web-doctor"
  retention_in_days = 30
}

# -----------------------------------------------------------------------------
# ALB — HTTP por enquanto. TODO (antes do piloto): domínio + certificado ACM
# e listener HTTPS 443 com redirect de HTTP para HTTPS. Ver docs/deploy.md.
# Roteamento: /api/* -> API; o resto -> web do médico (basePath /medico).
# -----------------------------------------------------------------------------
resource "aws_lb" "main" {
  count = var.enable_legacy ? 1 : 0

  name                       = "${var.project}-${var.environment}-alb"
  internal                   = false
  load_balancer_type         = "application"
  security_groups            = [var.alb_security_group_id]
  subnets                    = var.public_subnet_ids
  drop_invalid_header_fields = true
  desync_mitigation_mode     = "defensive"
}

resource "aws_lb_target_group" "api" {
  count = var.enable_legacy ? 1 : 0

  name        = "${var.project}-${var.environment}-api"
  port        = var.api_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = var.vpc_id

  health_check {
    path                = "/api/health"
    healthy_threshold   = 2
    unhealthy_threshold = 3
    timeout             = 5
    interval            = 30
  }
}

resource "aws_lb_target_group" "web" {
  count = var.enable_legacy ? 1 : 0

  name        = "${var.project}-${var.environment}-web"
  port        = var.web_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = var.vpc_id

  health_check {
    # Rota de health da web do médico (apps/web-doctor, basePath /medico).
    path                = "/medico/api/health"
    healthy_threshold   = 2
    unhealthy_threshold = 3
    timeout             = 5
    interval            = 30
  }
}

resource "aws_lb_listener" "http" {
  count = var.enable_legacy ? 1 : 0

  load_balancer_arn = aws_lb.main[0].arn
  port              = 80
  protocol          = "HTTP"

  dynamic "default_action" {
    for_each = nonsensitive(var.origin_verify_secret) == "" ? toset(["enabled"]) : toset([])
    content {
      type             = "forward"
      target_group_arn = aws_lb_target_group.web[0].arn
    }
  }
  dynamic "default_action" {
    for_each = nonsensitive(var.origin_verify_secret) != "" ? toset(["enabled"]) : toset([])
    content {
      type = "fixed-response"
      fixed_response {
        content_type = "text/plain"
        message_body = "Forbidden"
        status_code  = "403"
      }
    }
  }
}

resource "aws_lb_listener_rule" "api" {
  count        = var.enable_legacy && nonsensitive(var.origin_verify_secret) == "" ? 1 : 0
  listener_arn = aws_lb_listener.http[0].arn
  priority     = 10

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.api[0].arn
  }

  condition {
    path_pattern {
      values = ["/api/*"]
    }
  }
}

# Origin authentication (M2): when origin_verify_secret is set, only
# requests carrying CloudFront's X-Origin-Verify header reach a target
# group; everything else hits the listener default 403. This stops other
# CloudFront distributions (same prefix list) reaching the ALB directly.
resource "aws_lb_listener_rule" "api_origin_auth" {
  count        = var.enable_legacy && nonsensitive(var.origin_verify_secret) != "" ? 1 : 0
  listener_arn = aws_lb_listener.http[0].arn
  priority     = 5
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.api[0].arn
  }
  condition {
    path_pattern { values = ["/api/*"] }
  }
  condition {
    http_header {
      http_header_name = "X-Origin-Verify"
      values           = [var.origin_verify_secret]
    }
  }
}
resource "aws_lb_listener_rule" "web_origin_auth" {
  count        = var.enable_legacy && nonsensitive(var.origin_verify_secret) != "" ? 1 : 0
  listener_arn = aws_lb_listener.http[0].arn
  priority     = 6
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web[0].arn
  }
  condition {
    path_pattern { values = ["/*"] }
  }
  condition {
    http_header {
      http_header_name = "X-Origin-Verify"
      values           = [var.origin_verify_secret]
    }
  }
}

# -----------------------------------------------------------------------------
# Task definitions
# -----------------------------------------------------------------------------
resource "aws_ecs_task_definition" "api" {
  count = var.enable_legacy && var.api_image != "" ? 1 : 0

  family                   = "${var.project}-${var.environment}-api"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  # 512 MiB crash-looped on 2026-12-08: Java heap OOM while Spring Data
  # parsed repository JPQL at startup (CPU alarm followed). 1024 MiB plus
  # MaxRAMPercentage below was applied directly to staging first (task
  # definition revision 10); this codifies that live mitigation.
  cpu                = 256
  memory             = 1024
  execution_role_arn = aws_iam_role.execution[0].arn
  task_role_arn      = aws_iam_role.api_task[0].arn

  container_definitions = jsonencode([{
    name      = "api"
    image     = var.api_image
    essential = true

    portMappings = [{ containerPort = var.api_port, protocol = "tcp" }]

    environment = [
      { name = "DB_HOST", value = var.db_host },
      { name = "DB_PORT", value = "5432" },
      { name = "DB_NAME", value = var.db_name },
      { name = "DB_SSLMODE", value = "require" },
      { name = "PUBLIC_URL", value = length(var.auth_allowed_origins) > 0 ? var.auth_allowed_origins[0] : "https://app.patient-journey.local" },
      { name = "S3_DOCUMENTS_BUCKET", value = var.documents_bucket_name },
      { name = "SQS_EXTRACTION_QUEUE_URL", value = var.extraction_queue_url },
      { name = "AWS_REGION", value = var.aws_region },
      { name = "JAVA_TOOL_OPTIONS", value = "-XX:MaxRAMPercentage=70.0" },
      # Refresh cookie: Secure always in deployed environments; exact
      # Origin allowlist for CSRF (empty fails closed until domain/origin
      # is configured, same gate as documents CORS).
      { name = "AUTH_COOKIE_SECURE", value = "true" },
      { name = "AUTH_ALLOWED_ORIGINS", value = join(",", var.auth_allowed_origins) },
      # CloudFront sets CloudFront-Viewer-Address; API hashes it for the
      # shared auth limiter IP bucket and never stores/logs the raw value.
      { name = "AUTH_TRUST_VIEWER_ADDRESS_HEADER", value = "true" },
      { name = "PORT", value = tostring(var.api_port) }
    ]

    secrets = [
      { name = "DB_PASSWORD", valueFrom = "${var.db_secret_arn}:password::" },
      { name = "JWT_SECRET", valueFrom = aws_secretsmanager_secret.jwt.arn }
    ]

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.api[0].name
        awslogs-region        = var.aws_region
        awslogs-stream-prefix = "api"
      }
    }
  }])
}

resource "aws_ecs_task_definition" "web" {
  count = var.enable_legacy && var.web_image != "" ? 1 : 0

  family                   = "${var.project}-${var.environment}-web-doctor"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 256
  memory                   = 512
  execution_role_arn       = aws_iam_role.web_execution[0].arn
  task_role_arn            = aws_iam_role.web_task[0].arn

  container_definitions = jsonencode([{
    name      = "web"
    image     = var.web_image
    essential = true

    portMappings = [{ containerPort = var.web_port, protocol = "tcp" }]

    environment = [
      # A web chama a API pelo mesmo domínio (/api), via CloudFront.
      { name = "NEXT_PUBLIC_API_BASE_URL", value = "/api" },
      { name = "PORT", value = tostring(var.web_port) },
      { name = "HOSTNAME", value = "0.0.0.0" }
    ]

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.web[0].name
        awslogs-region        = var.aws_region
        awslogs-stream-prefix = "web"
      }
    }
  }])
}

# -----------------------------------------------------------------------------
# Services (só existem quando a imagem foi informada)
# -----------------------------------------------------------------------------
resource "aws_ecs_service" "api" {
  count = var.enable_legacy && var.api_image != "" ? 1 : 0

  name            = "${var.project}-${var.environment}-api"
  cluster         = aws_ecs_cluster.main[0].id
  task_definition = aws_ecs_task_definition.api[0].arn
  desired_count   = 1
  launch_type     = "FARGATE"
  # Spring Boot on 0.25 vCPU took 110-151s to start in staging; without a
  # grace period ELB health checks kill the task before it can answer.
  health_check_grace_period_seconds = 300

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.api_security_group_id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.api[0].arn
    container_name   = "api"
    container_port   = var.api_port
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
}

resource "aws_ecs_service" "web" {
  count = var.enable_legacy && var.web_image != "" ? 1 : 0

  name            = "${var.project}-${var.environment}-web-doctor"
  cluster         = aws_ecs_cluster.main[0].id
  task_definition = aws_ecs_task_definition.web[0].arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.web_security_group_id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.web[0].arn
    container_name   = "web"
    container_port   = var.web_port
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
}
