# Fila de extração + DLQ + worker Lambda (shell).
# Fluxo (plano técnico §5): upload -> API envia document_id na fila ->
# Lambda classifica/extrai -> grava documents/lab_results. Retentativas com
# backoff; após 3 tentativas a mensagem vai para a DLQ (nada se perde).
# Idempotência por document_id (Fase 1).
#
# A função Lambda só é criada com enable_worker = true, porque o runtime do
# handler ainda será decidido (Fase 4).
# A fila e a DLQ já existem desde a Fase 0: a API pode enfileirar e a
# operação pode inspecionar a DLQ mesmo antes do worker existir.

resource "aws_sqs_queue" "dlq" {
  name                      = "${var.project}-${var.environment}-extraction-dlq"
  message_retention_seconds = 1209600 # 14 dias

  tags = { Name = "${var.project}-${var.environment}-extraction-dlq" }
}

resource "aws_sqs_queue" "extraction" {
  name                       = "${var.project}-${var.environment}-extraction"
  visibility_timeout_seconds = 180
  message_retention_seconds  = 345600 # 4 dias

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.dlq.arn
    maxReceiveCount     = 3
  })

  tags = { Name = "${var.project}-${var.environment}-extraction" }
}

# -----------------------------------------------------------------------------
# Worker Lambda (shell — ativado quando o handler existir)
# -----------------------------------------------------------------------------
resource "aws_iam_role" "worker" {
  count = var.enable_worker ? 1 : 0
  name  = "${var.project}-${var.environment}-worker"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "lambda.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "worker_vpc" {
  count      = var.enable_worker ? 1 : 0
  role       = aws_iam_role.worker[0].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaVPCAccessExecutionRole"
}

resource "aws_iam_role_policy" "worker_access" {
  count = var.enable_worker ? 1 : 0
  name  = "worker-access"
  role  = aws_iam_role.worker[0].id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "S3LerDocumentos"
        Action   = ["s3:GetObject"]
        Effect   = "Allow"
        Resource = ["${var.documents_bucket_arn}/*"]
      },
      {
        Sid      = "SecretsLerSenhaBanco"
        Action   = ["secretsmanager:GetSecretValue"]
        Effect   = "Allow"
        Resource = [var.db_secret_arn]
      },
      {
        Sid      = "Logs"
        Action   = ["logs:CreateLogGroup", "logs:CreateLogStream", "logs:PutLogEvents"]
        Effect   = "Allow"
        Resource = ["arn:aws:logs:${var.aws_region}:*:*"]
      }
    ]
  })
}

resource "aws_lambda_function" "worker" {
  count = var.enable_worker ? 1 : 0

  function_name = "${var.project}-${var.environment}-extraction-worker"
  role          = aws_iam_role.worker[0].arn
  handler       = var.worker_handler
  runtime       = var.worker_runtime
  filename      = var.worker_zip_path
  timeout       = 120
  memory_size   = 512

  vpc_config {
    subnet_ids         = var.private_subnet_ids
    security_group_ids = [var.security_group_id]
  }

  environment {
    variables = {
      DB_HOST             = var.db_host
      DB_NAME             = var.db_name
      DB_SECRET_ARN       = var.db_secret_arn
      AWS_REGION          = var.aws_region
      S3_DOCUMENTS_BUCKET = var.documents_bucket_name
    }
  }

  depends_on = [aws_iam_role_policy_attachment.worker_vpc]
}

resource "aws_lambda_event_source_mapping" "worker_sqs" {
  count = var.enable_worker ? 1 : 0

  event_source_arn = aws_sqs_queue.extraction.arn
  function_name    = aws_lambda_function.worker[0].arn
  batch_size       = 1 # Um documento por vez: extração é pesada e idempotente por document_id.
}
