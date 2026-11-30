# Terraform: 미니 ERP의 AWS 구성을 코드로, LocalStack으로 확인

가상 데이터로 만든 개인 학습 프로젝트다. **실제 AWS에는 연결하지 않았고 과금되는 리소스는 만들지 않았다.** 수치는 맥북 한 대에서 잰 값이다(전체 표: [results/terraform-experiments.md](../results/terraform-experiments.md)).

## 문제 · 해결 · 결과

- **문제**: 미니 ERP를 AWS에 올리는 구성(네트워크, 이미지 저장소, ECS, ALB, RDS, 이벤트 큐)을 콘솔에서 손으로 만들면 재현도 검토도 안 된다. 그렇다고 검증하려고 과금 리소스를 만들 수도 없다.
- **해결**: 모듈 3개(network, storage, app)로 코드화하고, 세 가지로 비용 없이 검증했다. (1) 과금이 없는 부분(네트워크, S3, SQS, IAM)은 LocalStack에 실제로 apply한다. (2) 과금되는 부분(ALB, RDS, Fargate)은 네트워크를 끊은 채 plan만 한다. (3) 보안 규칙은 mock provider 기반 `terraform test`로 plan 단계에서 검사한다.
- **결과**: 모듈 테스트 17개 통과, 규칙을 일부러 깨면 테스트가 실패하는 것 확인. LocalStack에서 25개 리소스를 만들고 지웠으며(apply 약 57초, destroy 약 12초) apply 직후 plan은 변경 없음, 드리프트 2종을 감지하고 복구, 상태 잠금이 다른 실행을 거부했다. prod 구성은 네트워크 없는 plan으로 38개 생성이 확인됐다.

## 구조

```
infra/terraform
  modules/
    network   VPC, 퍼블릭·프라이빗 서브넷 2개씩, IGW, 라우트, 보안 그룹 3개(alb → app → db 순으로만 허용)
    storage   S3(버전 관리·암호화·퍼블릭 차단), SQS 이벤트 큐 + DLQ(3번 실패 시 이동), 태스크 IAM 역할(와일드카드 없음)
    app       ECR(태그 불변·푸시 스캔), ECS Fargate 서비스, ALB(인증서가 있으면 443 + 리다이렉트), RDS PostgreSQL 16
  envs/
    bootstrap  원격 상태용 S3 버킷 + DynamoDB 잠금 테이블 (LocalStack)
    local      network + storage를 LocalStack에 apply, 상태는 S3 + DynamoDB 잠금
    prod-plan  전체(network + storage + app), plan 전용, 가짜 자격 증명
infra/docker-compose.terraform.yml   Terraform 1.9.8, LocalStack 3.8.1
infra/experiments/run_experiments.py 3라운드 실험 실행기
```

## 선택과 이유

| 결정 | 대안 | 이유 |
|---|---|---|
| RDS 비밀번호는 `manage_master_user_password`(Secrets Manager가 관리) | 변수로 받아 코드·상태에 둠 | 비밀번호가 코드와 상태 파일에 들어가지 않는다. 테스트에서 `password == null`을 확인한다. |
| 보안 그룹은 앞 단계의 보안 그룹만 참조(alb → app → db) | CIDR로 열기 | DB를 CIDR로 열 수 없는 구조다. 일부러 열면 모듈 테스트가 잡는다. |
| 과금 리소스는 plan만, 나머지는 LocalStack apply | 전부 LocalStack, 전부 plan | LocalStack 무료판은 RDS·ECS·ALB를 지원하지 않는다. apply가 되는 부분은 실제로 돌려 드리프트와 상태 잠금까지 확인했다. |
| 규칙 검사는 mock provider `terraform test` | 별도 정책 도구 | 클라우드 호출 없이 plan 단계에서 돈다(모듈당 2~3초). |
| prod의 DB 삭제 보호·최종 스냅샷, dev는 끔 | 환경 무관 동일 | prod에서만 지우기 어렵게 한다. 테스트가 두 환경을 모두 확인한다. |

## 테스트 17개 (`terraform test`, mock provider)

| 모듈 | 확인한 것 |
|---|---|
| network (5) | 가용 영역마다 퍼블릭·프라이빗 서브넷 하나씩, 인터넷 경로는 퍼블릭 라우트에만, DB 보안 그룹은 앱 보안 그룹에서만 받음(CIDR 없음), 앱 보안 그룹은 ALB에서만 받음, 가용 영역 1개면 입력 검증이 막음 |
| storage (3) | 버킷 암호화·버전 관리·퍼블릭 차단 4종, 큐가 3번 실패하면 DLQ로 이동·큐 암호화, IAM 정책에 `*`·`s3:*` 없음 |
| app (9) | DB 암호화·비공개·비밀번호 없음·백업 7일, prod 삭제 보호·dev 해제, 공인 IP 없는 ECS와 배포 롤백, ECR 설정, 인증서 유무별 리스너, DB를 퍼블릭으로 열려 하면 사전 조건이 막음, 환경 값 검증 |

## 실측 요약

조건: MacBook Air M2 16GB, Docker, Terraform 1.9.8, AWS provider 5.100.0, LocalStack 3.8.1, 3라운드.

- LocalStack apply 25개 리소스 56.7~56.9초, 다시 plan 변경 없음, destroy 25개 11.9~12.1초.
- 드리프트: S3 버전 관리를 몰래 끄면 plan이 1건 변경으로 감지(복구 apply 약 8.5초), SQS 큐를 지우면 생성 1건·변경 1건으로 감지(복구 약 51초).
- 상태 잠금: 잠금 항목이 있으면 plan이 `Error acquiring the state lock`으로 1초 안에 거부.
- 네트워크 없는 plan(`--network none`) 성공: prod 구성 38개 생성, 과금 대상 RDS·ALB·ECS 서비스·ECS 클러스터·로그 그룹·ECR 각 1개는 만들지 않음.
- 변이 테스트: DB 보안 그룹에 `0.0.0.0/0`을 넣으면 5개 중 1개 실패.

## 실행

```bash
docker compose -f infra/docker-compose.terraform.yml up -d localstack
T="docker compose -f infra/docker-compose.terraform.yml run --rm"
$T -w /work/envs/bootstrap terraform init && $T -w /work/envs/bootstrap terraform apply -auto-approve
$T -w /work/envs/local terraform init && $T -w /work/envs/local terraform apply -auto-approve
$T -w /work/modules/app terraform init -backend=false && $T -w /work/modules/app terraform test   # 모듈 테스트
python3 infra/experiments/run_experiments.py 3        # 3라운드 실험 전체(Docker 필요)
docker compose -f infra/docker-compose.terraform.yml down -v
```

## 한계

- **실제 AWS에는 apply하지 않았다.** RDS, ECS, ALB, ECR이 실제로 어떻게 동작하는지, 비용이 얼마인지는 확인하지 못했다. 금액은 계산하지 않았다.
- **만들지 않은 과금 리소스**: ALB, RDS, ECS Fargate 서비스, NAT 게이트웨이(프라이빗 서브넷은 인터넷 경로가 없다), Kafka를 대신할 MSK. 앱을 Kafka 대신 SQS로 이을지, MSK를 쓸지는 정하지 않았다.
- LocalStack 무료판 한계로 ALB·RDS·ECS·ECR은 apply 대상이 아니다. prod-plan의 plan 결과는 "코드가 유효하고 38개를 만든다"까지만 말해 준다.
- S3 수명주기 규칙은 LocalStack에서 provider 대기가 3분 뒤 타임아웃된다(원인 미확인). local 환경에서만 `enable_lifecycle = false`로 껐다.
- 상태 잠금은 잠금 항목을 직접 넣어 거부 동작만 확인했고, 두 사람이 동시에 apply하는 경합은 재지 않았다.
- HTTPS 인증서(ACM)와 도메인은 만들지 않았고, 인증서를 넘기면 443 리스너가 생기는 구성만 테스트했다.
- 상태 저장소는 LocalStack 안의 S3·DynamoDB이고, 실제 AWS의 접근 권한·KMS 암호화 설정은 다루지 않았다.
