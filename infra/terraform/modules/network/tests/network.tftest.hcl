mock_provider "aws" {}

variables {
  name = "t"
  azs  = ["ap-northeast-2a", "ap-northeast-2c"]
}

run "서브넷은_가용영역마다_퍼블릭과_프라이빗이_하나씩이다" {
  command = plan
  assert {
    condition     = length(aws_subnet.public) == 2 && length(aws_subnet.private) == 2
    error_message = "서브넷 수가 가용 영역 수와 다르다."
  }
  assert {
    condition     = alltrue([for s in aws_subnet.public : s.map_public_ip_on_launch == false])
    error_message = "퍼블릭 서브넷에서도 인스턴스에 공인 IP를 자동으로 붙이면 안 된다."
  }
}

run "인터넷_경로는_퍼블릭_라우트_테이블에만_걸린다" {
  command = apply
  assert {
    condition     = aws_route.public_internet.destination_cidr_block == "0.0.0.0/0"
    error_message = "퍼블릭 인터넷 경로가 없다."
  }
  assert {
    condition     = aws_route.public_internet.route_table_id == aws_route_table.public.id
    error_message = "인터넷 경로가 퍼블릭 라우트 테이블에 걸려 있지 않다."
  }
}

run "DB_보안그룹은_앱_보안그룹에서만_받는다" {
  command = plan
  assert {
    condition     = length(aws_security_group.db.ingress) == 1
    error_message = "DB 보안 그룹 인바운드 규칙은 하나여야 한다."
  }
  assert {
    condition     = try(length(one(aws_security_group.db.ingress).cidr_blocks), 0) == 0
    error_message = "DB 보안 그룹이 CIDR로 열려 있다."
  }
  assert {
    condition     = length(one(aws_security_group.db.ingress).security_groups) == 1
    error_message = "DB는 앱 보안 그룹 하나에서만 받아야 한다."
  }
}

run "앱_보안그룹은_ALB_보안그룹에서만_받는다" {
  command = plan
  assert {
    condition     = try(length(one(aws_security_group.app.ingress).cidr_blocks), 0) == 0
    error_message = "앱 보안 그룹이 CIDR로 열려 있다."
  }
}

run "가용영역이_하나면_입력_검증에서_막는다" {
  command = plan
  variables {
    azs = ["ap-northeast-2a"]
  }
  expect_failures = [var.azs]
}
