# Alarmes (CloudWatch + SNS) — plano técnico §2: alarme de custo em
# $60/mês desde o dia um. Se disparar, parar e diagnosticar antes de escalar.
# O alarme de billing usa o provider us-east-1 (a métrica AWS/Billing só
# existe lá); os demais usam o provider padrão (sa-east-1).

terraform {
  required_providers {
    aws = {
      source                = "hashicorp/aws"
      version               = "~> 5.0"
      configuration_aliases = [aws.useast1]
    }
  }
}

resource "aws_sns_topic" "alarms" {
  name = "${var.project}-${var.environment}-alarms"
}

resource "aws_sns_topic_subscription" "email" {
  count     = var.alert_email != "" ? 1 : 0
  topic_arn = aws_sns_topic.alarms.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

# O alarme de billing vive em us-east-1 e só aceita ações na mesma região:
# apontar para o tópico de sa-east-1 falha com "Invalid region sa-east-1
# specified. Only us-east-1 is supported." Por isso um tópico próprio lá.
resource "aws_sns_topic" "billing_alarms" {
  provider = aws.useast1

  name = "${var.project}-${var.environment}-billing-alarms"
}

resource "aws_sns_topic_subscription" "billing_email" {
  provider = aws.useast1

  count     = var.alert_email != "" ? 1 : 0
  topic_arn = aws_sns_topic.billing_alarms.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

# Custo estimado mensal (USD). Métrica publicada com atraso de ~6h.
resource "aws_cloudwatch_metric_alarm" "billing" {
  provider = aws.useast1

  alarm_name          = "${var.project}-${var.environment}-custo-mensal"
  alarm_description   = "Custo estimado mensal >= $${var.billing_threshold_usd}. Parar e diagnosticar antes de escalar."
  comparison_operator = "GreaterThanOrEqualToThreshold"
  evaluation_periods  = 1
  metric_name         = "EstimatedCharges"
  namespace           = "AWS/Billing"
  period              = 21600
  statistic           = "Maximum"
  threshold           = var.billing_threshold_usd
  treat_missing_data  = "notBreaching"

  dimensions = {
    Currency = "USD"
  }

  alarm_actions = [aws_sns_topic.billing_alarms.arn]
}

# ---------------------------------------------------------------------------
# Single-host pilot alarms (teardown: the ECS/ALB/RDS alarms above were
# deleted with the legacy stack). The host is now the whole app tier, so
# its status checks, CPU, disk and the 6-hourly Postgres backup are the
# signals that matter. Disk/memory come from the CloudWatch agent the
# host bootstrap installs (docs/single-host-pilot.md); until the agent
# reports (first host replacement after this PR), those two alarms sit
# in INSUFFICIENT_DATA and do not fire.
# ---------------------------------------------------------------------------

# Host failed an EC2 status check (hardware / impaired instance).
resource "aws_cloudwatch_metric_alarm" "host_status_check" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-host-status-check"
  alarm_description   = "Pilot host falhou no status check da EC2. Verificar o host via SSM; se for hardware, substituir o host (o volume de dados do Postgres é reanexado)."
  comparison_operator = "GreaterThanOrEqualToThreshold"
  evaluation_periods  = 1
  metric_name         = "StatusCheckFailed"
  namespace           = "AWS/EC2"
  period              = 300
  statistic           = "Maximum"
  threshold           = 1
  treat_missing_data  = "notBreaching"

  dimensions = {
    InstanceId = var.host_instance_id
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "host_cpu" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-host-cpu-alto"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "CPUUtilization"
  namespace           = "AWS/EC2"
  period              = 300
  statistic           = "Average"
  threshold           = 80
  treat_missing_data  = "notBreaching"

  dimensions = {
    InstanceId = var.host_instance_id
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

# Disk used on the Postgres data volume (CloudWatch agent, CWAgent).
# A SEARCH query is used because the agent publishes disk_used_percent
# with device/fstype dimensions that vary by host.
resource "aws_cloudwatch_metric_alarm" "host_disk_data" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-host-disco-dados-alto"
  alarm_description   = "Volume de dados do Postgres acima de 85% usado. Expandir o volume EBS ou podar backups/documentos; disco cheio derruba o Postgres."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  threshold           = 85
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "disk"
    expression  = "SEARCH('{CWAgent,InstanceId,device,fstype,path} MetricName=\"disk_used_percent\" AND InstanceId=\"${var.host_instance_id}\" AND path=\"/var/lib/pj-postgres\"', 'Average', 300)"
    label       = "disk_used_percent /var/lib/pj-postgres"
    return_data = true
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "host_disk_root" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-host-disco-raiz-alto"
  alarm_description   = "Disco raiz do host acima de 85% usado. Podar imagens Docker antigas (docker image prune) ou logs."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  threshold           = 85
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "disk"
    expression  = "SEARCH('{CWAgent,InstanceId,device,fstype,path} MetricName=\"disk_used_percent\" AND InstanceId=\"${var.host_instance_id}\" AND path=\"/\"', 'Average', 300)"
    label       = "disk_used_percent /"
    return_data = true
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "host_memory" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-host-memoria-alta"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "mem_used_percent"
  namespace           = "CWAgent"
  period              = 300
  statistic           = "Average"
  threshold           = 85
  treat_missing_data  = "notBreaching"

  dimensions = {
    InstanceId = var.host_instance_id
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

# Backup do Postgres (6h, pj-backup.timer): backup.sh publica
# BackupSuccess=1 em PatientJourney/Pilot a cada backup bem-sucedido.
# Sem nenhum ponto em 6h o alarme dispara (missing data = breaching).
resource "aws_cloudwatch_metric_alarm" "host_backup_missing" {
  count = var.pilot_enabled ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-backup-faltando"
  alarm_description   = "Nenhum backup do Postgres em 6h. Verificar pj-backup.timer no host (systemctl status) e o bucket de backups; RPO do piloto é 6h."
  comparison_operator = "LessThanThreshold"
  evaluation_periods  = 1
  metric_name         = "BackupSuccess"
  namespace           = "PatientJourney/Pilot"
  period              = 21600
  statistic           = "Sum"
  threshold           = 1
  treat_missing_data  = "breaching"

  dimensions = {
    Environment = var.environment
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

# AWS Budget (monthly cost): the billing alarm above watches estimated
# charges, this budget is the second line — 80% actual and 100%
# actual/forecasted notify the same SNS topic.
resource "aws_budgets_budget" "monthly_cost" {
  name         = "${var.project}-${var.environment}-custo-mensal"
  budget_type  = "COST"
  limit_amount = tostring(var.billing_threshold_usd)
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  notification {
    comparison_operator       = "GREATER_THAN"
    threshold                 = 80
    threshold_type            = "PERCENTAGE"
    notification_type         = "ACTUAL"
    subscriber_sns_topic_arns = [aws_sns_topic.alarms.arn]
  }

  notification {
    comparison_operator       = "GREATER_THAN"
    threshold                 = 100
    threshold_type            = "PERCENTAGE"
    notification_type         = "ACTUAL"
    subscriber_sns_topic_arns = [aws_sns_topic.alarms.arn]
  }

  notification {
    comparison_operator       = "GREATER_THAN"
    threshold                 = 100
    threshold_type            = "PERCENTAGE"
    notification_type         = "FORECASTED"
    subscriber_sns_topic_arns = [aws_sns_topic.alarms.arn]
  }
}

# Extração parada/falhando: erros da Lambda e mensagens na DLQ.
resource "aws_cloudwatch_metric_alarm" "worker_errors" {
  count = var.worker_function_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-worker-erros"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "Errors"
  namespace           = "AWS/Lambda"
  period              = 300
  statistic           = "Sum"
  threshold           = 3
  treat_missing_data  = "notBreaching"

  dimensions = {
    FunctionName = var.worker_function_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "extraction_dlq_depth" {
  count = var.extraction_dlq_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-extracao-dlq"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateNumberOfMessagesVisible"
  namespace           = "AWS/SQS"
  period              = 300
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"

  dimensions = {
    QueueName = var.extraction_dlq_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}
