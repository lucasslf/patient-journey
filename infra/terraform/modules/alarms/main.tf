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

# CPU do serviço da API (só existe quando o serviço existe).
resource "aws_cloudwatch_metric_alarm" "api_cpu" {
  count = var.api_service_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-api-cpu-alto"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "CPUUtilization"
  namespace           = "AWS/ECS"
  period              = 300
  statistic           = "Average"
  threshold           = 80
  treat_missing_data  = "notBreaching"

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.api_service_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "web_cpu" {
  count = var.web_service_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-web-cpu-alto"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "CPUUtilization"
  namespace           = "AWS/ECS"
  period              = 300
  statistic           = "Average"
  threshold           = 80
  treat_missing_data  = "notBreaching"

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.web_service_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "rds_free_storage" {
  alarm_name          = "${var.project}-${var.environment}-rds-espaco-livre-baixo"
  comparison_operator = "LessThanThreshold"
  evaluation_periods  = 1
  metric_name         = "FreeStorageSpace"
  namespace           = "AWS/RDS"
  period              = 300
  statistic           = "Average"
  threshold           = 1073741824 # 1 GiB
  treat_missing_data  = "breaching"

  dimensions = {
    DBInstanceIdentifier = var.db_instance_id
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "alb_5xx" {
  alarm_name          = "${var.project}-${var.environment}-alb-5xx"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "HTTPCode_Target_5XX_Count"
  namespace           = "AWS/ApplicationELB"
  period              = 300
  statistic           = "Sum"
  threshold           = 10
  treat_missing_data  = "notBreaching"

  dimensions = {
    LoadBalancer = var.alb_arn_suffix
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

# Memória ECS: o crash-loop OOM de 2026-12-08 apareceu como CPU alta;
# memória alta é o sinal direto.
resource "aws_cloudwatch_metric_alarm" "api_memory" {
  count = var.api_service_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-api-memoria-alta"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "MemoryUtilization"
  namespace           = "AWS/ECS"
  period              = 300
  statistic           = "Average"
  threshold           = 85
  treat_missing_data  = "notBreaching"

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.api_service_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "web_memory" {
  count = var.web_service_name != "" ? 1 : 0

  alarm_name          = "${var.project}-${var.environment}-web-memoria-alta"
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 2
  metric_name         = "MemoryUtilization"
  namespace           = "AWS/ECS"
  period              = 300
  statistic           = "Average"
  threshold           = 85
  treat_missing_data  = "notBreaching"

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = var.web_service_name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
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
