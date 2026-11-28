# LocalStack(Docker)에 실제로 apply하는 환경. 네트워크와 스토리지(S3, SQS, IAM)만 만든다.
terraform {
  required_version = ">= 1.6"
  required_providers {
    aws = { source = "hashicorp/aws", version = "~> 5.70" }
  }
  backend "s3" {
    bucket         = "mini-erp-tfstate"
    key            = "local/terraform.tfstate"
    region         = "ap-northeast-2"
    dynamodb_table = "mini-erp-tflock"
    endpoints = {
      s3       = "http://localstack:4566"
      dynamodb = "http://localstack:4566"
      sts      = "http://localstack:4566"
    }
    access_key                  = "test"
    secret_key                  = "test"
    use_path_style              = true
    skip_credentials_validation = true
    skip_metadata_api_check     = true
    skip_requesting_account_id  = true
    skip_region_validation      = true
  }
}

variable "endpoint" {
  type    = string
  default = "http://localstack:4566"
}

provider "aws" {
  region                      = "ap-northeast-2"
  access_key                  = "test"
  secret_key                  = "test"
  s3_use_path_style           = true
  skip_credentials_validation = true
  skip_metadata_api_check     = true
  skip_requesting_account_id  = true
  endpoints {
    s3  = var.endpoint
    sqs = var.endpoint
    iam = var.endpoint
    ec2 = var.endpoint
    sts = var.endpoint
  }
}

locals {
  name = "mini-erp-local"
  tags = { Project = "mini-erp", Environment = "dev", ManagedBy = "terraform" }
}

module "network" {
  source = "../../modules/network"
  name   = local.name
  azs    = ["ap-northeast-2a", "ap-northeast-2c"]
  tags   = local.tags
}

module "storage" {
  source        = "../../modules/storage"
  name          = local.name
  force_destroy = true
  # LocalStack 3.8에서 수명주기 규칙은 만들어지지만 provider의 읽기 확인이 3분 뒤 타임아웃된다(원인 미확인).
  enable_lifecycle = false
  tags          = local.tags
}

output "vpc_id" { value = module.network.vpc_id }
output "queue_url" { value = module.storage.queue_url }
output "bucket" { value = module.storage.bucket }
