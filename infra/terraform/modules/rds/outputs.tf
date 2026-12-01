output "endpoint" {
  value = aws_db_instance.main.endpoint
}

output "address" {
  value = aws_db_instance.main.address
}

output "instance_id" {
  value = aws_db_instance.main.id
}

output "master_secret_arn" {
  value = aws_secretsmanager_secret.db_master.arn
}
