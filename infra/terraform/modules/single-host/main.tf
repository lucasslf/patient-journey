# Single-host pilot (user decision 2026-12-11): one EC2 host runs the API,
# doctor web, patient PWA static files and Postgres, replacing ECS Fargate
# + ALB + RDS + NAT gateway for the pilot. S3 documents, SQS and the
# extraction Lambda stay managed. This module is only instantiated when
# enable_single_host_pilot = true, beside the current staging stack;
# cutover (CloudFront origin + worker DB + private-subnet NAT route) is a
# separate flag. Nothing here deletes the old stack. See
# docs/single-host-pilot.md for cutover/rollback/teardown order.
#
# Trade-offs accepted for the pilot: single-host availability, host is
# also the NAT for the private subnets (Lambda egress), Postgres backups
# are 6h pg_dump to S3 (RPO <=6h, no PITR), we own OS patching.

data "aws_ami" "al2023_arm64" {
  count       = var.ami_id == "" ? 1 : 0
  most_recent = true
  owners      = ["amazon"]

  # Standard AL2023 only. The broad "al2023-ami-*-arm64" glob also
  # matches al2023-ami-minimal-*, which ships without the SSM agent;
  # most_recent picked a minimal image on 2026-12-11 and the host
  # never registered with SSM, so deploys (SendCommand) could not
  # reach it. The versioned standard name excludes minimal/ECS/etc.
  filter {
    name   = "name"
    values = ["al2023-ami-2023.*-kernel-*-arm64"]
  }
  filter {
    name   = "architecture"
    values = ["arm64"]
  }
  filter {
    name   = "virtualization-type"
    values = ["hvm"]
  }
}

data "aws_ec2_managed_prefix_list" "cloudfront_origin_facing" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

# The data volume's AZ comes from the subnet, never from the instance:
# deriving it from aws_instance.host makes it "known after apply" when
# the host is replaced (AMI change), and availability_zone is ForceNew
# on aws_ebs_volume, so the plan would replace the prevent_destroy
# Postgres volume and fail. Subnet AZ is stable across replacements.
data "aws_subnet" "host" {
  id = var.public_subnet_id
}

locals {
  name = "${var.project}-${var.environment}-pilot"
}

# ---------------------------------------------------------------------------
# Security group: CloudFront -> 80, worker Lambda -> 5432 (Postgres)
# and -> 443 (NAT transit, see below), nothing else.
# No SSH (SSM Session Manager / Run Command only).
# ---------------------------------------------------------------------------
resource "aws_security_group" "host" {
  name        = "${local.name}-host"
  description = "Single-host pilot: HTTP only from CloudFront, Postgres only from extraction worker."
  vpc_id      = var.vpc_id

  ingress {
    description     = "HTTP somente do CloudFront"
    from_port       = 80
    to_port         = 80
    protocol        = "tcp"
    prefix_list_ids = [data.aws_ec2_managed_prefix_list.cloudfront_origin_facing.id]
  }

  ingress {
    description     = "PostgreSQL a partir do worker Lambda"
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [var.worker_security_group_id]
  }

  # NAT transit: after cutover the worker Lambda (private subnets) egresses
  # through this host (ip_forward + MASQUERADE). Forwarded packets still hit
  # this SG's ingress on the destination port, so without 443 here the
  # worker's HTTPS to Secrets Manager / Gemini / S3 times out even though
  # the route and iptables rules are correct. This bit us 2026-12-20:
  # extraction failed on every message since cutover until this rule was
  # added live; codified here so the next apply keeps it.
  ingress {
    description     = "HTTPS do worker Lambda via NAT do host (Secrets Manager/Gemini/S3)"
    from_port       = 443
    to_port         = 443
    protocol        = "tcp"
    security_groups = [var.worker_security_group_id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = { Name = "${local.name}-host-sg" }
}

# ---------------------------------------------------------------------------
# DB password secret. Same JSON shape as the RDS master secret so the
# extraction worker reads it unchanged after cutover.
# ---------------------------------------------------------------------------
resource "random_password" "db" {
  length           = 32
  special          = true
  override_special = "!#$%&*-_=+"
}

resource "aws_secretsmanager_secret" "db" {
  name                    = "${local.name}-db"
  description             = "Senha do Postgres no host do piloto (${var.project}/${var.environment})."
  recovery_window_in_days = 30
}

resource "aws_secretsmanager_secret_version" "db" {
  secret_id = aws_secretsmanager_secret.db.id
  secret_string = jsonencode({
    username = var.db_username
    password = random_password.db.result
    host     = aws_instance.host.private_ip
    port     = 5432
    dbname   = var.db_name
  })
}

# ---------------------------------------------------------------------------
# Backup bucket: SSE-KMS (dedicated CMK), versioning, Object Lock
# governance on the daily prefix via default retention, lifecycle expiry.
# ---------------------------------------------------------------------------
resource "aws_kms_key" "backups" {
  description             = "Patient Journey pilot Postgres backups (${var.environment})"
  enable_key_rotation     = true
  deletion_window_in_days = 30
}

resource "aws_kms_alias" "backups" {
  name          = "alias/${local.name}-backups"
  target_key_id = aws_kms_key.backups.key_id
}

resource "random_pet" "backup_suffix" {
  length = 2
}

resource "aws_s3_bucket" "backups" {
  bucket        = "${local.name}-backups-${random_pet.backup_suffix.id}"
  force_destroy = false

  # Object Lock must be enabled at creation; default retention below
  # applies governance lock to every object (daily + intraday). The
  # lifecycle expiry therefore only takes effect after lock expiry for
  # intraday objects too; sizes are tiny at pilot scale.
  object_lock_enabled = true

  tags = { Name = "${local.name}-backups" }
}

resource "aws_s3_bucket_object_lock_configuration" "backups" {
  bucket = aws_s3_bucket.backups.id

  rule {
    default_retention {
      mode = "GOVERNANCE"
      days = var.backup_retention_days
    }
  }
}

resource "aws_s3_bucket_public_access_block" "backups" {
  bucket                  = aws_s3_bucket.backups.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "backups" {
  bucket = aws_s3_bucket.backups.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "backups" {
  bucket = aws_s3_bucket.backups.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = "aws:kms"
      kms_master_key_id = aws_kms_key.backups.arn
    }
    bucket_key_enabled = true
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "backups" {
  bucket = aws_s3_bucket.backups.id

  rule {
    id     = "expire-intraday"
    status = "Enabled"
    filter {
      prefix = "intraday/"
    }
    expiration {
      days = 3
    }
    noncurrent_version_expiration {
      noncurrent_days = 3
    }
  }

  rule {
    id     = "expire-daily"
    status = "Enabled"
    filter {
      prefix = "daily/"
    }
    expiration {
      days = var.backup_retention_days + 7
    }
    noncurrent_version_expiration {
      noncurrent_days = 7
    }
  }

  rule {
    id     = "abort-incomplete-multipart"
    status = "Enabled"
    filter {}
    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }
}

# Deny anything not encrypted with the pilot CMK, and deny non-TLS.
resource "aws_s3_bucket_policy" "backups" {
  bucket = aws_s3_bucket.backups.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "DenyUnencryptedUploads"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:PutObject"
        Resource  = "${aws_s3_bucket.backups.arn}/*"
        Condition = {
          StringNotEquals = {
            "s3:x-amz-server-side-encryption" = "aws:kms"
          }
        }
      },
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource = [
          aws_s3_bucket.backups.arn,
          "${aws_s3_bucket.backups.arn}/*",
        ]
        Condition = {
          Bool = { "aws:SecureTransport" = "false" }
        }
      },
    ]
  })
}

# ---------------------------------------------------------------------------
# IAM: host role = API task permissions + ECR pull + secrets + backups +
# PWA sync + SSM. No broader access.
# ---------------------------------------------------------------------------
resource "aws_iam_role" "host" {
  name = "${local.name}-host"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "host_ssm" {
  role       = aws_iam_role.host.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_cloudwatch_log_group" "host" {
  name              = "/ec2/${local.name}"
  retention_in_days = 30
}

resource "aws_iam_role_policy" "host" {
  name = "pilot-host-access"
  role = aws_iam_role.host.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "EcrPullImages"
        Action   = ["ecr:BatchCheckLayerAvailability", "ecr:GetDownloadUrlForLayer", "ecr:BatchGetImage"]
        Effect   = "Allow"
        Resource = [var.api_ecr_repository_arn, var.web_ecr_repository_arn]
      },
      {
        Sid      = "EcrAuthToken"
        Action   = ["ecr:GetAuthorizationToken"]
        Effect   = "Allow"
        Resource = ["*"]
      },
      {
        # Same document access as the ECS API task role (incl.
        # GetObjectVersion for versioned presigned downloads, PR #75).
        Sid      = "S3Documentos"
        Action   = ["s3:GetObject", "s3:GetObjectVersion", "s3:PutObject", "s3:DeleteObject", "s3:DeleteObjectVersion"]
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
        Sid      = "SqsEnvioExtracao"
        Action   = ["sqs:SendMessage", "sqs:GetQueueUrl", "sqs:GetQueueAttributes"]
        Effect   = "Allow"
        Resource = [var.extraction_queue_arn]
      },
      {
        Sid      = "SecretsLer"
        Action   = ["secretsmanager:GetSecretValue"]
        Effect   = "Allow"
        Resource = [aws_secretsmanager_secret.db.arn, var.jwt_secret_arn]
      },
      {
        Sid      = "PwaSyncLeitura"
        Action   = ["s3:GetObject"]
        Effect   = "Allow"
        Resource = ["${var.pwa_bucket_arn}/*"]
      },
      {
        Sid      = "PwaSyncListar"
        Action   = ["s3:ListBucket"]
        Effect   = "Allow"
        Resource = [var.pwa_bucket_arn]
      },
      {
        Sid      = "Backups"
        Action   = ["s3:PutObject", "s3:GetObject", "s3:ListBucket"]
        Effect   = "Allow"
        Resource = [aws_s3_bucket.backups.arn, "${aws_s3_bucket.backups.arn}/*"]
      },
      {
        Sid      = "BackupsKms"
        Action   = ["kms:GenerateDataKey", "kms:Decrypt", "kms:DescribeKey"]
        Effect   = "Allow"
        Resource = [aws_kms_key.backups.arn]
      },
      {
        Sid      = "Logs"
        Action   = ["logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogStreams"]
        Effect   = "Allow"
        Resource = ["${aws_cloudwatch_log_group.host.arn}:*"]
      },
      {
        # backup.sh BackupSuccess metric + CloudWatch agent disk/mem.
        Sid      = "CloudWatchMetrics"
        Action   = ["cloudwatch:PutMetricData"]
        Effect   = "Allow"
        Resource = ["*"]
      },
    ]
  })
}

resource "aws_iam_instance_profile" "host" {
  name = "${local.name}-host"
  role = aws_iam_role.host.name
}

# ---------------------------------------------------------------------------
# Host + data volume + EIP
# ---------------------------------------------------------------------------
resource "aws_instance" "host" {
  ami                    = var.ami_id != "" ? var.ami_id : data.aws_ami.al2023_arm64[0].id
  instance_type          = var.instance_type
  subnet_id              = var.public_subnet_id
  vpc_security_group_ids = [aws_security_group.host.id]
  iam_instance_profile   = aws_iam_instance_profile.host.name

  # NAT duty for private subnets after cutover.
  source_dest_check = false

  metadata_options {
    http_endpoint = "enabled"
    http_tokens   = "required"
    # Hop limit 2: the API container obtains instance-role credentials
    # via IMDS (S3 presigning, SQS). No other container needs it, but
    # IMDS cannot be scoped per-container; accepted pilot trade-off.
    http_put_response_hop_limit = 2
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = 20
    encrypted   = true
    # Root holds only OS + Docker images + /opt/pj, all regenerated by
    # bootstrap on replacement; Postgres data is on the separate
    # prevent_destroy volume below. Deleting the root on termination
    # avoids orphaned volumes accumulating across host replacements.
    delete_on_termination = true
  }

  # Rendered bootstrap exceeds EC2's 16 KB user_data limit; gzip it.
  # cloud-init detects the gzip magic and decompresses before running.
  user_data_base64 = base64gzip(templatefile("${path.module}/files/user-data.sh.tftpl", {
    project                = var.project
    environment            = var.environment
    aws_region             = var.aws_region
    db_name                = var.db_name
    db_username            = var.db_username
    db_secret_arn          = aws_secretsmanager_secret.db.arn
    jwt_secret_arn         = var.jwt_secret_arn
    public_url             = length(var.auth_allowed_origins) > 0 ? var.auth_allowed_origins[0] : "https://app.patient-journey.local"
    auth_allowed_origins   = join(",", var.auth_allowed_origins)
    documents_bucket_name  = var.documents_bucket_name
    extraction_queue_url   = var.extraction_queue_url
    api_ecr_repository_url = var.api_ecr_repository_url
    web_ecr_repository_url = var.web_ecr_repository_url
    pwa_bucket_name        = var.pwa_bucket_name
    backup_bucket_name     = aws_s3_bucket.backups.id
    backup_kms_key_id      = aws_kms_key.backups.arn
    log_group_name         = aws_cloudwatch_log_group.host.name
    origin_verify_secret   = var.origin_verify_secret
    vpc_cidr               = var.vpc_cidr
    compose_file           = file("${path.module}/files/docker-compose.yml")
    nginx_file             = file("${path.module}/files/nginx.conf")
    backup_script          = file("${path.module}/files/backup.sh")
    restore_drill_script   = file("${path.module}/files/restore-drill.sh")
    deploy_script          = file("${path.module}/files/deploy.sh")
    refresh_env_script     = file("${path.module}/files/refresh-env.sh")
  }))
  user_data_replace_on_change = false

  tags = { Name = local.name }

  lifecycle {
    # Bootstrap tweaks alone must not replace the host, but an AMI
    # change must: ami is ForceNew, and the 2026-12-11 minimal-AMI
    # host (no SSM agent) can only be fixed by replacement.
    # Replacement is safe by design: Postgres lives on the separate
    # prevent_destroy EBS volume (reattached to the new instance in
    # the same subnet/AZ), the EIP re-associates, and bootstrap is
    # idempotent (existing filesystem on the data volume is kept).
    # Note most_recent means a new standard AL2023 release will also
    # replace the host on the next apply; that is the accepted pilot
    # patching mechanism, with brief downtime before cutover.
    ignore_changes = [user_data, user_data_base64]
  }
}

resource "aws_ebs_volume" "data" {
  availability_zone = data.aws_subnet.host.availability_zone
  size              = var.data_volume_size_gb
  type              = "gp3"
  encrypted         = true

  tags = { Name = "${local.name}-postgres-data" }

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_volume_attachment" "data" {
  device_name = "/dev/sdf"
  volume_id   = aws_ebs_volume.data.id
  instance_id = aws_instance.host.id
}

resource "aws_eip" "host" {
  domain   = "vpc"
  instance = aws_instance.host.id

  tags = { Name = "${local.name}-eip" }
}

# Daily EBS snapshots of the Postgres volume (second layer under the
# pg_dump backups; crash-consistent, restore = attach + replay).
resource "aws_iam_role" "dlm" {
  name = "${local.name}-dlm"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Action    = "sts:AssumeRole"
      Effect    = "Allow"
      Principal = { Service = "dlm.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy_attachment" "dlm" {
  role       = aws_iam_role.dlm.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSDataLifecycleManagerServiceRole"
}

resource "aws_dlm_lifecycle_policy" "data_snapshots" {
  description        = "Patient Journey pilot Postgres volume daily snapshots"
  execution_role_arn = aws_iam_role.dlm.arn
  state              = "ENABLED"

  policy_details {
    resource_types = ["VOLUME"]
    target_tags = {
      Name = "${local.name}-postgres-data"
    }
    schedule {
      name = "daily"
      create_rule {
        interval      = 24
        interval_unit = "HOURS"
        times         = ["04:30"]
      }
      retain_rule {
        count = 7
      }
      copy_tags = true
    }
  }
}
