mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = {
      json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}"
    }
  }
}

variables {
  name               = "t"
  environment        = "prod"
  vpc_id             = "vpc-1"
  public_subnet_ids  = ["subnet-a", "subnet-b"]
  private_subnet_ids = ["subnet-c", "subnet-d"]
  alb_sg_id          = "sg-alb"
  app_sg_id          = "sg-app"
  db_sg_id           = "sg-db"
  task_role_arn      = "arn:aws:iam::000000000000:role/t"
}

run "DB는_암호화되고_비공개이며_비밀번호가_코드에_없다" {
  command = plan
  assert {
    condition     = aws_db_instance.erp.storage_encrypted && !aws_db_instance.erp.publicly_accessible
    error_message = "DB 암호화나 비공개 설정이 틀렸다."
  }
  assert {
    condition     = aws_db_instance.erp.manage_master_user_password == true && aws_db_instance.erp.password == null
    error_message = "DB 비밀번호가 코드나 상태에 들어간다."
  }
  assert {
    condition     = aws_db_instance.erp.backup_retention_period >= 7
    error_message = "백업 보존이 7일 미만이다."
  }
}

run "prod에서는_삭제_보호가_켜지고_dev에서는_꺼진다" {
  command = plan
  assert {
    condition     = aws_db_instance.erp.deletion_protection && !aws_db_instance.erp.skip_final_snapshot
    error_message = "prod DB에 삭제 보호나 최종 스냅샷이 없다."
  }
}

run "dev에서는_삭제_보호가_없다" {
  command = plan
  variables {
    environment = "dev"
  }
  assert {
    condition     = !aws_db_instance.erp.deletion_protection && aws_db_instance.erp.skip_final_snapshot
    error_message = "dev DB 삭제 보호 설정이 틀렸다."
  }
}

run "앱은_공인_IP_없이_프라이빗_서브넷에서_돈다" {
  command = plan
  assert {
    condition     = one(aws_ecs_service.app.network_configuration).assign_public_ip == false
    error_message = "ECS 태스크에 공인 IP가 붙는다."
  }
  assert {
    condition     = aws_ecs_service.app.deployment_circuit_breaker[0].rollback
    error_message = "배포 서킷브레이커 롤백이 꺼져 있다."
  }
}

run "이미지_저장소는_태그_불변이고_푸시할_때_스캔한다" {
  command = plan
  assert {
    condition     = aws_ecr_repository.app.image_tag_mutability == "IMMUTABLE" && aws_ecr_repository.app.image_scanning_configuration[0].scan_on_push
    error_message = "ECR 설정이 틀렸다."
  }
}

run "인증서가_없으면_80이_앱으로_가고_HTTPS_리스너는_없다" {
  command = plan
  assert {
    condition     = length(aws_lb_listener.https) == 0 && one(aws_lb_listener.http.default_action).type == "forward"
    error_message = "인증서 없는 구성이 틀렸다."
  }
}

run "인증서가_있으면_80은_443으로_리다이렉트된다" {
  command = plan
  variables {
    certificate_arn = "arn:aws:acm:ap-northeast-2:000000000000:certificate/x"
  }
  assert {
    condition     = length(aws_lb_listener.https) == 1 && one(aws_lb_listener.http.default_action).type == "redirect"
    error_message = "HTTPS 리다이렉트 구성이 틀렸다."
  }
}

run "DB를_퍼블릭으로_열려_하면_사전_조건에서_막는다" {
  command = plan
  variables {
    db_publicly_accessible = true
  }
  expect_failures = [aws_db_instance.erp]
}

run "environment가_허용값이_아니면_막는다" {
  command = plan
  variables {
    environment = "qa"
  }
  expect_failures = [var.environment]
}
