terraform {
  required_version = ">= 1.10.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.90"
    }
  }

  # Native S3 state locking (no DynamoDB table needed in Terraform 1.10+)
  backend "s3" {
    bucket       = "g1-cmms-tfstate-prod"
    key          = "prod/terraform.tfstate"
    region       = "us-east-1"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.aws_region
  default_tags {
    tags = {
      Project     = "g1-cmms"
      Environment = "prod"
      ManagedBy   = "terraform"
    }
  }
}

variable "aws_region" {
  type    = string
  default = "us-east-1"
  validation {
    condition     = contains(["us-east-1", "mx-central-1"], var.aws_region)
    error_message = "Supported regions per ADR-012 are us-east-1 and mx-central-1."
  }
}
variable "db_master_password" {
  type      = string
  sensitive = true
}
variable "certificate_arn" { type = string }
variable "hosted_zone_id" { type = string }
variable "domain_name" {
  type    = string
  default = "api.g1-cmms.dev"
}
variable "keycloak_domain_name" {
  type    = string
  default = "auth.g1-cmms.dev"
}
variable "alert_email" { type = string }
variable "api_image_tag" {
  type    = string
  default = "latest"
}

locals {
  name_prefix = "g1-cmms-prod"
}

module "network" {
  source      = "../../modules/network"
  name_prefix = local.name_prefix
  vpc_cidr    = "10.20.0.0/16"
}

module "ecr" {
  source      = "../../modules/ecr"
  name_prefix = local.name_prefix
}

module "s3" {
  source      = "../../modules/s3"
  name_prefix = local.name_prefix
}

module "secrets" {
  source      = "../../modules/secrets"
  name_prefix = local.name_prefix
}

module "rds" {
  source            = "../../modules/rds"
  name_prefix       = local.name_prefix
  subnet_ids        = module.network.private_db_subnet_ids
  security_group_id = module.network.rds_sg_id
  db_name           = "g1_cmms"
  master_username   = "g1_owner"
  master_password   = var.db_master_password
  multi_az          = true
}

module "alb" {
  source               = "../../modules/alb"
  name_prefix          = local.name_prefix
  vpc_id               = module.network.vpc_id
  subnet_ids           = module.network.public_subnet_ids
  security_group_id    = module.network.alb_sg_id
  certificate_arn      = var.certificate_arn
  keycloak_domain_name = var.keycloak_domain_name
}

module "dns" {
  source         = "../../modules/dns"
  hosted_zone_id = var.hosted_zone_id
  domain_name    = var.domain_name
  alb_dns_name   = module.alb.alb_dns_name
  alb_zone_id    = module.alb.alb_zone_id
}

module "iam" {
  source        = "../../modules/iam"
  name_prefix   = local.name_prefix
  github_repo   = "Francisco-cor/g1-cmms"
  s3_bucket_arn = module.s3.bucket_arn
  secret_arns = [
    module.secrets.db_app_secret_arn,
    module.secrets.db_owner_secret_arn,
    module.secrets.keycloak_client_secret_arn,
  ]
}

module "ecs" {
  source                     = "../../modules/ecs"
  name_prefix                = local.name_prefix
  aws_region                 = var.aws_region
  subnet_ids                 = module.network.public_subnet_ids
  ecs_sg_id                  = module.network.ecs_sg_id
  execution_role_arn         = module.iam.ecs_execution_role_arn
  task_role_arn              = module.iam.ecs_task_role_arn
  api_image                  = "${module.ecr.api_repository_url}:${var.api_image_tag}"
  api_target_group_arn       = module.alb.api_target_group_arn
  keycloak_target_group_arn  = module.alb.keycloak_target_group_arn
  db_endpoint                = module.rds.endpoint
  db_app_secret_arn          = module.secrets.db_app_secret_arn
  db_owner_secret_arn        = module.secrets.db_owner_secret_arn
  keycloak_client_secret_arn = module.secrets.keycloak_client_secret_arn
  oidc_issuer_uri            = "https://${var.keycloak_domain_name}/realms/g1-cmms"
  keycloak_hostname          = "https://${var.keycloak_domain_name}"
  s3_attachments_bucket      = module.s3.bucket_name
  api_desired_count          = 2
  use_spot                   = false
}

module "budgets" {
  source              = "../../modules/budgets"
  name_prefix         = local.name_prefix
  monthly_limit_usd   = "100"
  alert_threshold_pct = 80
  alert_email         = var.alert_email
}

output "alb_dns_name" { value = module.alb.alb_dns_name }
output "ecr_api_url" { value = module.ecr.api_repository_url }
output "github_deploy_role_arn" { value = module.iam.github_deploy_role_arn }
