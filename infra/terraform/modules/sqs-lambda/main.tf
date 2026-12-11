# Fila de extração + DLQ + worker Lambda.
# Fluxo (plano técnico §5): upload -> API envia document_id na fila ->
# Lambda classifica/extrai (Bedrock Converse, uma chamada estruturada) ->
# grava documents/lab_results. Idempotência por document_id + lease de claim.
#
# Worker: Java 21, handler puro (apps/worker), decisão de 2026-12-07.
# A função só é criada com enable_worker = true (staging nesta fatia;
# produção desligado). A fila e a DLQ existem desde a Fase 0.

data "aws_caller_identity" "current" {}

resource "aws_sqs_queue" "dlq" {
  name                      = "${var.project}-${var.environment}-extraction-dlq"
  message_retention_seconds = 1209600 # 14 dias

  tags = { Name = "${var.project}-${var.environment}-extraction-dlq" }
}

resource "aws_sqs_queue" "extraction" {
  name = "${var.project}-${var.environment}-extraction"
  # 6x o timeout da Lambda (150s), conforme a orientação da AWS para event
  # source SQS: sem isso, uma extração lenta é reentregue no meio do voo e
  # paga uma segunda chamada ao modelo.
  visibility_timeout_seconds = 900
  message_retention_seconds  = 345600 # 4 dias

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.dlq.arn
    maxReceiveCount     = 5
  })

  tags = { Name = "${var.project}-${var.environment}-extraction" }
}

# -----------------------------------------------------------------------------
# Worker Lambda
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

# Gemini API key placeholder: Terraform creates the secret container only.
# The real key is set out of band (console/CLI) and never committed; the
# worker refuses to run while the value still contains REPLACE_ME.
# Free-tier caveat: only synthetic/own test documents until the Google
# project is on the paid tier (see docs/decisions.md).
resource "aws_secretsmanager_secret" "gemini_api_key" {
  count       = var.enable_worker ? 1 : 0
  name        = "${var.project}-${var.environment}-gemini-api-key"
  description = "Gemini API key for the extraction worker (value set out of band)."

  tags = { Name = "${var.project}-${var.environment}-gemini-api-key" }
}

resource "aws_secretsmanager_secret_version" "gemini_api_key_placeholder" {
  count     = var.enable_worker ? 1 : 0
  secret_id = aws_secretsmanager_secret.gemini_api_key[0].id
  secret_string = jsonencode({
    apiKey = "REPLACE_ME"
  })

  lifecycle {
    ignore_changes = [secret_string]
  }
}

locals {
  bedrock_profile_arn = "arn:aws:bedrock:${var.aws_region}:${data.aws_caller_identity.current.account_id}:inference-profile/${var.bedrock_model_id}"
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
        Action   = ["s3:GetObject", "s3:GetObjectVersion"]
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
        Sid      = "SecretsLerChaveGemini"
        Action   = ["secretsmanager:GetSecretValue"]
        Effect   = "Allow"
        Resource = [aws_secretsmanager_secret.gemini_api_key[0].arn]
      },
      {
        # O event source SQS consome a fila com a role da função.
        Sid      = "SQSConsumirFilaExtracao"
        Action   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:GetQueueAttributes"]
        Effect   = "Allow"
        Resource = [aws_sqs_queue.extraction.arn]
      },
      {
        # Só o inference profile configurado. Para profile global, o IAM
        # exige o profile, o foundation model na região de origem e o ARN
        # sem região (que representa as demais regiões de destino), sempre
        # através do profile.
        Sid      = "BedrockInvocarProfile"
        Action   = ["bedrock:InvokeModel"]
        Effect   = "Allow"
        Resource = [local.bedrock_profile_arn]
      },
      {
        Sid    = "BedrockInvocarModeloOrigem"
        Action = ["bedrock:InvokeModel"]
        Effect = "Allow"
        Resource = [
          "arn:aws:bedrock:${var.aws_region}::foundation-model/${var.bedrock_foundation_model_id}",
        ]
        Condition = {
          StringEquals = {
            "bedrock:InferenceProfileArn" = local.bedrock_profile_arn
            "aws:RequestedRegion"         = var.aws_region
          }
        }
      },
      {
        Sid    = "BedrockInvocarModeloGlobal"
        Action = ["bedrock:InvokeModel"]
        Effect = "Allow"
        Resource = [
          "arn:aws:bedrock:::foundation-model/${var.bedrock_foundation_model_id}",
        ]
        Condition = {
          StringEquals = {
            "bedrock:InferenceProfileArn" = local.bedrock_profile_arn
            "aws:RequestedRegion"         = "unspecified"
          }
        }
      },
      {
        Sid      = "Logs"
        Action   = ["logs:CreateLogGroup", "logs:CreateLogStream", "logs:PutLogEvents"]
        Effect   = "Allow"
        Resource = ["arn:aws:logs:${var.aws_region}:*:log-group:/aws/lambda/${var.project}-${var.environment}-extraction-worker:*"]
      }
    ]
  })
}

resource "aws_cloudwatch_log_group" "worker" {
  count             = var.enable_worker ? 1 : 0
  name              = "/aws/lambda/${var.project}-${var.environment}-extraction-worker"
  retention_in_days = 30
}

resource "aws_lambda_function" "worker" {
  count = var.enable_worker ? 1 : 0

  function_name = "${var.project}-${var.environment}-extraction-worker"
  role          = aws_iam_role.worker[0].arn
  handler       = var.worker_handler
  runtime       = var.worker_runtime
  filename      = var.worker_zip_path
  # try(): com o worker desligado (produção) o zip pode não existir no runner.
  source_code_hash = try(filebase64sha256(var.worker_zip_path), null)
  # Uma chamada Converse (a primeira compilação da gramática estruturada pode
  # levar ~90s) + leitura do original + escrita. Visibility da fila = 6x isto.
  timeout     = 150
  memory_size = 1024
  # Cost/abuse cap (lows): extraction is per-upload Bedrock spend.
  # Default null = disabled: reserved concurrency must leave >=10
  # unreserved account-wide, and the current account limit is too low
  # (reserved=5 failed the staging deploy). Opt in via
  # worker_reserved_concurrent_executions once the limit is raised.
  reserved_concurrent_executions = var.worker_reserved_concurrent_executions

  vpc_config {
    subnet_ids         = var.private_subnet_ids
    security_group_ids = [var.security_group_id]
  }

  # AWS_REGION is reserved and provided by the Lambda runtime.
  environment {
    variables = {
      DB_HOST                   = var.db_host
      DB_PORT                   = "5432"
      DB_NAME                   = var.db_name
      DB_SECRET_ARN             = var.db_secret_arn
      S3_DOCUMENTS_BUCKET       = var.documents_bucket_name
      EXTRACTION_PROVIDER       = var.extraction_provider
      GEMINI_MODEL_ID           = var.gemini_model_id
      GEMINI_API_KEY_SECRET_ARN = aws_secretsmanager_secret.gemini_api_key[0].arn
      BEDROCK_MODEL_ID          = var.bedrock_model_id
      MAX_RECEIVE_COUNT         = "5"
    }
  }

  depends_on = [aws_iam_role_policy_attachment.worker_vpc, aws_cloudwatch_log_group.worker]
}

resource "aws_lambda_event_source_mapping" "worker_sqs" {
  count = var.enable_worker ? 1 : 0

  event_source_arn = aws_sqs_queue.extraction.arn
  function_name    = aws_lambda_function.worker[0].arn
  batch_size       = 1 # Um documento por vez: extração é pesada e idempotente por document_id.
}
