variable "name_prefix" { type = string }

resource "aws_secretsmanager_secret" "db_app" {
  name                    = "${var.name_prefix}/db/app"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret" "db_owner" {
  name                    = "${var.name_prefix}/db/owner"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret" "keycloak_client" {
  name                    = "${var.name_prefix}/keycloak/client"
  recovery_window_in_days = 7
}

output "db_app_secret_arn" { value = aws_secretsmanager_secret.db_app.arn }
output "db_owner_secret_arn" { value = aws_secretsmanager_secret.db_owner.arn }
output "keycloak_client_secret_arn" { value = aws_secretsmanager_secret.keycloak_client.arn }
