mock_provider "aws" {
  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::000000000000:policy/t-app" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::000000000000:role/t-task" }
  }
  mock_resource "aws_sqs_queue" {
    defaults = { arn = "arn:aws:sqs:ap-northeast-2:000000000000:t-events" }
  }
  mock_resource "aws_s3_bucket" {
    defaults = { arn = "arn:aws:s3:::t-artifacts" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = {
      json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}"
    }
  }
}

variables {
  name = "t"
}

run "버킷은_암호화_버전관리_퍼블릭_차단이_켜져_있다" {
  command = plan
  assert {
    condition     = aws_s3_bucket_versioning.artifacts.versioning_configuration[0].status == "Enabled"
    error_message = "버전 관리가 꺼져 있다."
  }
  assert {
    condition     = one(aws_s3_bucket_server_side_encryption_configuration.artifacts.rule).apply_server_side_encryption_by_default[0].sse_algorithm == "AES256"
    error_message = "서버 측 암호화가 없다."
  }
  assert {
    condition = alltrue([
      aws_s3_bucket_public_access_block.artifacts.block_public_acls,
      aws_s3_bucket_public_access_block.artifacts.block_public_policy,
      aws_s3_bucket_public_access_block.artifacts.ignore_public_acls,
      aws_s3_bucket_public_access_block.artifacts.restrict_public_buckets,
    ])
    error_message = "퍼블릭 접근 차단이 일부만 켜져 있다."
  }
}

run "이벤트_큐는_3번_실패하면_DLQ로_간다" {
  command = apply
  assert {
    condition     = jsondecode(aws_sqs_queue.events.redrive_policy).maxReceiveCount == 3
    error_message = "maxReceiveCount가 3이 아니다."
  }
  assert {
    condition     = aws_sqs_queue.events.sqs_managed_sse_enabled && aws_sqs_queue.dlq.sqs_managed_sse_enabled
    error_message = "큐 암호화가 꺼져 있다."
  }
}

run "IAM_정책에_와일드카드_액션과_리소스가_없다" {
  command = plan
  assert {
    condition     = alltrue([for s in data.aws_iam_policy_document.app.statement : !contains(s.actions, "*") && !contains(s.resources, "*")])
    error_message = "정책에 * 액션이나 * 리소스가 있다."
  }
  assert {
    condition     = alltrue([for s in data.aws_iam_policy_document.app.statement : alltrue([for a in s.actions : !endswith(a, ":*")])])
    error_message = "서비스 전체 와일드카드(s3:*)가 있다."
  }
}
