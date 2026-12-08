# S3 — 3 buckets, todos com acesso público bloqueado, versionamento e
# criptografia em repouso (SSE-S3). Acesso só via URL pré-assinada de curta
# duração (documentos/relatórios) ou via CloudFront com OAC (app paciente).
# Nomes com sufixo aleatório porque nomes de bucket são globais.

resource "random_pet" "suffix" {
  length = 2
}

locals {
  buckets = {
    documents = {
      name        = "${var.project}-${var.environment}-documents-${random_pet.suffix.id}"
      description = "Originais dos documentos enviados pelos pacientes."
    }
    reports = {
      name        = "${var.project}-${var.environment}-reports-${random_pet.suffix.id}"
      description = "PDFs de relatório gerados para o médico."
    }
    pwa = {
      name = "${var.project}-${var.environment}-pwa-${random_pet.suffix.id}"
      # Sem parênteses/vírgula: valores de tag do S3 rejeitam esses caracteres.
      description = "Export estático do app do paciente PWA servido pelo CloudFront."
    }
  }
}

resource "aws_s3_bucket" "buckets" {
  for_each = local.buckets

  bucket = each.value.name

  tags = {
    Name      = each.value.name
    Descricao = each.value.description
  }
}

resource "aws_s3_bucket_public_access_block" "buckets" {
  for_each = aws_s3_bucket.buckets

  bucket = each.value.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "buckets" {
  for_each = aws_s3_bucket.buckets

  bucket = each.value.id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "buckets" {
  for_each = aws_s3_bucket.buckets

  bucket = each.value.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "buckets" {
  for_each = aws_s3_bucket.buckets

  bucket = each.value.id

  rule {
    id     = "abort-incomplete-multipart"
    status = "Enabled"

    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }
}

# O bucket do PWA é lido pelo CloudFront via Origin Access Control (OAC).
# A policy que permite o acesso é criada no módulo cloudfront (precisa do
# ARN da distribuição), então aqui só expomos os dados necessários.

# Browser uploads/downloads use short-lived presigned URLs directly against
# S3, so the documents bucket needs CORS. This does not make objects public:
# every PUT/GET still needs a valid presigned URL. Origins are exact and
# configured per environment; empty means no browser CORS rule at all.
resource "aws_s3_bucket_cors_configuration" "documents" {
  count = length(var.documents_cors_allowed_origins) > 0 ? 1 : 0

  bucket = aws_s3_bucket.buckets["documents"].id

  cors_rule {
    allowed_headers = ["content-type", "content-length"]
    allowed_methods = ["PUT", "GET", "HEAD"]
    allowed_origins = var.documents_cors_allowed_origins
    expose_headers  = ["ETag"]
    max_age_seconds = 300
  }
}
