output "instance_id" {
  value = aws_instance.host.id
}

output "private_ip" {
  value = aws_instance.host.private_ip
}

output "public_dns" {
  description = "CloudFront origin domain after cutover (EIP public DNS)."
  value       = aws_eip.host.public_dns
}

output "primary_network_interface_id" {
  description = "ENI used as the private-subnet NAT target after cutover."
  value       = aws_instance.host.primary_network_interface_id
}

output "db_secret_arn" {
  value     = aws_secretsmanager_secret.db.arn
  sensitive = true
}

output "backup_bucket_name" {
  value = aws_s3_bucket.backups.id
}

output "security_group_id" {
  value = aws_security_group.host.id
}
