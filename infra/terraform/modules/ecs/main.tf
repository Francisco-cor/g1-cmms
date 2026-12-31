variable "name_prefix" { type = string }
variable "aws_region" { type = string }
variable "subnet_ids" { type = list(string) }
variable "ecs_sg_id" { type = string }
variable "execution_role_arn" { type = string }
variable "task_role_arn" { type = string }
variable "api_image" { type = string }
variable "api_target_group_arn" { type = string }
variable "keycloak_target_group_arn" { type = string }
variable "db_endpoint" { type = string }
variable "db_app_secret_arn" { type = string }
variable "db_owner_secret_arn" { type = string }
variable "keycloak_client_secret_arn" { type = string }
variable "oidc_issuer_uri" { type = string }
variable "keycloak_hostname" { type = string }
variable "s3_attachments_bucket" { type = string }
variable "api_desired_count" {
  type    = number
  default = 2
}
variable "use_spot" {
  type    = bool
  default = false
}

resource "aws_ecs_cluster" "this" {
  name = "${var.name_prefix}-cluster"
  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

resource "aws_cloudwatch_log_group" "api" {
  name              = "/ecs/${var.name_prefix}/api"
  retention_in_days = 14
}

resource "aws_cloudwatch_log_group" "keycloak" {
  name              = "/ecs/${var.name_prefix}/keycloak"
  retention_in_days = 14
}

resource "aws_ecs_task_definition" "api" {
  family                   = "${var.name_prefix}-api"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = "512"
  memory                   = "1024"
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([{
    name      = "api"
    image     = var.api_image
    essential = true
    portMappings = [{
      containerPort = 8080
      protocol      = "tcp"
    }]
    environment = [
      { name = "DB_URL", value = "jdbc:postgresql://${var.db_endpoint}/g1_cmms" },
      { name = "SPRING_PROFILES_ACTIVE", value = "oidc" },
      { name = "SPRING_FLYWAY_ENABLED", value = "false" },
      { name = "G1_OIDC_ENABLED", value = "true" },
      { name = "OIDC_ISSUER_URI", value = var.oidc_issuer_uri },
      { name = "S3_ATTACHMENTS_BUCKET", value = var.s3_attachments_bucket },
      { name = "SESSION_COOKIE_SECURE", value = "true" }
    ]
    secrets = [
      { name = "DB_APP_USERNAME", valueFrom = "${var.db_app_secret_arn}:username::" },
      { name = "DB_APP_PASSWORD", valueFrom = "${var.db_app_secret_arn}:password::" },
      { name = "KEYCLOAK_CLIENT_SECRET", valueFrom = "${var.keycloak_client_secret_arn}:client_secret::" }
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.api.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "api"
      }
    }
  }])
}

# One-shot migration task definition (ADR-014) executed before rolling deploy
resource "aws_ecs_task_definition" "flyway_migrate" {
  family                   = "${var.name_prefix}-flyway-migrate"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = "256"
  memory                   = "512"
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([{
    name      = "flyway-migrate"
    image     = var.api_image
    essential = true
    environment = [
      { name = "DB_URL", value = "jdbc:postgresql://${var.db_endpoint}/g1_cmms" },
      { name = "SPRING_MAIN_WEB_APPLICATION_TYPE", value = "none" },
      { name = "SPRING_FLYWAY_ENABLED", value = "true" }
    ]
    secrets = [
      { name = "DB_APP_USERNAME", valueFrom = "${var.db_app_secret_arn}:username::" },
      { name = "DB_APP_PASSWORD", valueFrom = "${var.db_app_secret_arn}:password::" },
      { name = "DB_MIGRATION_USERNAME", valueFrom = "${var.db_owner_secret_arn}:username::" },
      { name = "DB_MIGRATION_PASSWORD", valueFrom = "${var.db_owner_secret_arn}:password::" }
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.api.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "migrate"
      }
    }
  }])
}

resource "aws_ecs_service" "api" {
  name            = "${var.name_prefix}-api"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.api.arn
  desired_count   = var.api_desired_count

  capacity_provider_strategy {
    capacity_provider = var.use_spot ? "FARGATE_SPOT" : "FARGATE"
    weight            = 1
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = var.subnet_ids
    security_groups  = [var.ecs_sg_id]
    assign_public_ip = true
  }

  load_balancer {
    target_group_arn = var.api_target_group_arn
    container_name   = "api"
    container_port   = 8080
  }
}

resource "aws_ecs_task_definition" "keycloak" {
  family                   = "${var.name_prefix}-keycloak"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = "512"
  memory                   = "1024"
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.task_role_arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  container_definitions = jsonencode([{
    name      = "keycloak"
    image     = "quay.io/keycloak/keycloak:26.1"
    essential = true
    command   = ["start", "--optimized"]
    portMappings = [{
      containerPort = 8080
      protocol      = "tcp"
    }]
    environment = [
      { name = "KC_DB", value = "postgres" },
      { name = "KC_DB_URL", value = "jdbc:postgresql://${var.db_endpoint}/g1_cmms" },
      { name = "KC_HOSTNAME", value = var.keycloak_hostname },
      { name = "KC_PROXY_HEADERS", value = "xforwarded" },
      { name = "KC_HTTP_ENABLED", value = "true" },
      { name = "KC_HEALTH_ENABLED", value = "true" }
    ]
    secrets = [
      { name = "KC_DB_USERNAME", valueFrom = "${var.db_owner_secret_arn}:username::" },
      { name = "KC_DB_PASSWORD", valueFrom = "${var.db_owner_secret_arn}:password::" }
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.keycloak.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "keycloak"
      }
    }
  }])
}

resource "aws_ecs_service" "keycloak" {
  name            = "${var.name_prefix}-keycloak"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.keycloak.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = var.subnet_ids
    security_groups  = [var.ecs_sg_id]
    assign_public_ip = true
  }

  load_balancer {
    target_group_arn = var.keycloak_target_group_arn
    container_name   = "keycloak"
    container_port   = 8080
  }
}

output "cluster_name" { value = aws_ecs_cluster.this.name }
output "api_service_name" { value = aws_ecs_service.api.name }
output "migrate_task_family" { value = aws_ecs_task_definition.flyway_migrate.family }
