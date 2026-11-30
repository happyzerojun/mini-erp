# Terraform·LocalStack 실험 결과

가상 데이터로 돌린 개인 학습 프로젝트의 측정값이다. 실제 AWS에는 연결하지 않았고 과금은 없다.

## 측정 조건

- 장비: MacBook Air M2 16GB. Docker VM은 메모리 8GB·CPU 8개. 모든 도구를 Docker 컨테이너로 실행했다(맥에는 Terraform이 설치되어 있지 않다).
- Terraform 1.9.8, AWS provider 5.100.0, LocalStack 3.8.1(S3, SQS, IAM, EC2, DynamoDB, STS), AWS CLI 2.17.0. 시간에는 컨테이너 기동(약 1초)이 들어 있다.
- 라운드마다 LocalStack 컨테이너와 상태를 새로 만들고 3라운드를 돌렸다. 값이 거의 같아서 범위로 적는다.
- 원본: `results/terraform-runs/round*.json`, 실행기: `infra/experiments/run_experiments.py`.

## 1. LocalStack에 실제로 apply (환경 `envs/local`: 네트워크 + 스토리지)

| 항목 | 값 (3라운드) |
|---|---|
| 상태 저장소 부트스트랩(S3 버킷 + DynamoDB 잠금 테이블) | 3개 리소스, 7.6~7.7초 |
| `init` | 5.7~5.9초 |
| `plan` (생성 25개) | 4.4~4.8초 |
| `apply` | 25개 생성, 56.7~56.9초 |
| apply 직후 다시 `plan` | 변경 없음(종료 코드 0), 5.7~5.8초 |
| API로 확인 | 서브넷 4개, SQS 큐 2개(`events`, `events-dlq`), S3 버전 관리 Enabled, DB 보안 그룹에 CIDR 규칙 없음 |
| 원격 상태 | S3에 상태 파일 3개 버전이 쌓임 |
| `destroy` | 25개 삭제, 11.9~12.1초, 큐와 VPC가 남지 않음 |

apply 시간의 대부분은 SQS 큐 생성이었다(드리프트 실험에서 큐 하나를 다시 만드는 데 51초). 이 지연이 LocalStack 쪽 때문인지 provider 대기 방식 때문인지는 확인하지 못했다.

## 2. 드리프트: 콘솔에서 몰래 바꾼 상황

| 시나리오 | plan 결과 | 복구 |
|---|---|---|
| S3 버전 관리를 API로 Suspended로 바꿈 | 변경 1건 감지(종료 코드 2) | apply 8.4~8.6초, Enabled로 복구 |
| SQS 이벤트 큐를 API로 삭제 | 생성 1건, 변경 1건 감지 | apply 51.1~51.5초, 큐 복구 |

## 3. 상태 잠금

DynamoDB 잠금 테이블에 다른 사람이 잡은 것처럼 항목을 직접 넣고 `plan -lock-timeout=0s`를 실행하면 `Error acquiring the state lock`으로 0.7~0.9초 만에 거부됐다. 항목을 지운 뒤에는 plan이 다시 정상(변경 없음)이었다. 동시에 두 apply를 돌려 경합시키지는 않았다.

## 4. 과금 리소스는 plan만 (환경 `envs/prod-plan`)

가짜 자격 증명과 계정 ID 검증 생략으로 설정했고, 실행은 `docker run --network none`(네트워크 없음)으로 했다. 네트워크가 없어도 plan이 성공했으므로(종료 코드 0) 실제 AWS 호출이 없다는 근거가 된다.

| 항목 | 값 (3라운드 동일) |
|---|---|
| plan 결과 | 생성 38개, 변경·삭제 0 (JSON의 action은 create와 데이터 소스 read뿐) |
| plan 시간 | 2.1~2.3초 |
| 과금 대상 리소스 | RDS 인스턴스 1, ALB 1, ECS 서비스 1(Fargate), ECS 클러스터 1, 로그 그룹 1, ECR 1 (만들지 않음) |
| 정책 점검(plan JSON) | 인터넷 경로(0.0.0.0/0) 라우트 1개(퍼블릭만), DB publicly_accessible = false |

금액은 계산하지 않았다.

## 5. 모듈 테스트와 변이

`terraform test`(mock provider)는 network 5개, storage 3개, app 9개, 합계 17개가 3라운드 모두 통과했다(모듈당 2.1~3.0초). 규칙이 실제로 잡히는지 보려고 network 모듈에서 DB 보안 그룹에 `0.0.0.0/0` 인바운드를 일부러 넣었더니 테스트 5개 중 1개가 실패했다(4 통과, 1 실패). 3라운드 모두 같았다.

## 측정하지 않은 것

- 실제 AWS에서의 apply, 비용, RDS·ECS·ALB·ECR의 실제 동작. LocalStack 무료판에서 지원하지 않아 만들지 않았다.
- 두 사람이 동시에 apply할 때의 경합 시간.
- S3 수명주기 규칙: LocalStack에서 규칙은 만들어지지만 provider의 읽기 확인이 3분 뒤 타임아웃된다(원인 미확인). local 환경에서만 `enable_lifecycle = false`로 껐고, 모듈 테스트와 prod-plan에는 포함돼 있다.
