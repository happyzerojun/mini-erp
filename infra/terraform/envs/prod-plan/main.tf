# plan 전용 환경. 가짜 자격 증명과 계정 ID 검증 생략으로 실제 AWS에 아무 호출도 하지 않는다. apply하지 않는다.
terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 5.70" }
  }
}

provider "aws" {
  region                      = "ap-northeast-2"
  access_key                  = "plan-only"
  secret_key                  = "plan-only"
  skip_credentials_validation = true
  skip_metadata_api_check     = true
  skip_requesting_account_id  = true
  skip_region_validation      = true
}

variable "environment" {
  type    = string
  default = "prod"
}
variable "certificate_arn" {
  type    = string
  default = null
}

locals {
  name = "mini-erp-${var.environment}"
  tags = { Project = "mini-erp", Environment = var.environment, ManagedBy = "terraform" }
}

module "network" {
  source = "../../modules/network"
  name   = local.name
  azs    = ["ap-northeast-2a", "ap-northeast-2c"]
  tags   = local.tags
}

module "storage" {
  source = "../../modules/storage"
  name   = local.name
  tags   = local.tags
}

module "app" {
  source             = "../../modules/app"
  name               = local.name
  environment        = var.environment
  vpc_id             = module.network.vpc_id
  public_subnet_ids  = module.network.public_subnet_ids
  private_subnet_ids = module.network.private_subnet_ids
  alb_sg_id          = module.network.alb_sg_id
  app_sg_id          = module.network.app_sg_id
  db_sg_id           = module.network.db_sg_id
  task_role_arn      = module.storage.task_role_arn
  certificate_arn    = var.certificate_arn
  db_multi_az        = var.environment == "prod"
  tags               = local.tags
}

output "alb_dns_name" { value = module.app.alb_dns_name }
