output "queue_url" {
  value = aws_sqs_queue.extraction.url
}

output "queue_arn" {
  value = aws_sqs_queue.extraction.arn
}

output "dlq_url" {
  value = aws_sqs_queue.dlq.url
}

output "dlq_arn" {
  value = aws_sqs_queue.dlq.arn
}

output "worker_function_name" {
  description = "Vazio enquanto o worker não estiver ativado."
  value       = var.enable_worker ? aws_lambda_function.worker[0].function_name : ""
}

output "dlq_name" {
  value = aws_sqs_queue.dlq.name
}
