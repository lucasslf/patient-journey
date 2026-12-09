# RDS PostgreSQL 16 — Multi-AZ opt-in por custo (M20; ver backup-restore),
# criptografia em repouso, SSL obrigatório, snapshots automáticos.
# A senha master é gerada aqui e guardada no Secrets Manager; nada de
# senha em tfvars, variável de ambiente ou repositório (plano técnico §7).

resource "random_password" "db_master" {
  length           = 32
  special          = true
  override_special = "!#$%&*-_=+"
}

resource "aws_secretsmanager_secret" "db_master" {
  name                    = "${var.project}-${var.environment}-rds-master"
  description             = "Senha master do RDS (${var.project}/${var.environment})."
  recovery_window_in_days = 30
}

resource "aws_secretsmanager_secret_version" "db_master" {
  secret_id = aws_secretsmanager_secret.db_master.id
  secret_string = jsonencode({
    username = var.db_username
    password = random_password.db_master.result
    host     = aws_db_instance.main.address
    port     = 5432
    dbname   = var.db_name
  })
}

resource "aws_db_subnet_group" "main" {
  name       = "${var.project}-${var.environment}-rds-subnets"
  subnet_ids = var.private_subnet_ids

  tags = { Name = "${var.project}-${var.environment}-rds-subnets" }
}

resource "aws_db_parameter_group" "main" {
  name   = "${var.project}-${var.environment}-pg16"
  family = "postgres16"

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "main" {
  identifier     = "${var.project}-${var.environment}-db"
  engine         = "postgres"
  engine_version = "16"

  instance_class    = var.instance_class
  allocated_storage = 20
  storage_type      = "gp3"
  storage_encrypted = true

  db_name  = var.db_name
  username = var.db_username
  password = random_password.db_master.result

  multi_az            = var.multi_az
  publicly_accessible = false

  db_subnet_group_name   = aws_db_subnet_group.main.name
  vpc_security_group_ids = [var.security_group_id]
  parameter_group_name   = aws_db_parameter_group.main.name

  backup_retention_period    = var.backup_retention_days
  backup_window              = "03:00-04:00"
  maintenance_window         = "sun:04:00-sun:05:00"
  auto_minor_version_upgrade = true
  deletion_protection        = var.deletion_protection
  skip_final_snapshot        = false
  copy_tags_to_snapshot      = true
  # M20: keep automated backups if the instance is ever deleted; manual
  # cleanup is an explicit, recorded operator decision (small pilot cost).
  delete_automated_backups  = false
  final_snapshot_identifier = "${var.project}-${var.environment}-db-final"

  tags = { Name = "${var.project}-${var.environment}-db" }
}
