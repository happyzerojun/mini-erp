# CI/CD 전 구간 자동화: Jenkins → 이미지(SHA 태그) → GitOps 태그 커밋 → ArgoCD

소스 커밋 한 번이 "테스트 → jar → 이미지 → 취약점 스캔 → 레지스트리 푸시 → GitOps 매니페스트의 이미지 태그 커밋 → ArgoCD 동기화 → 새 파드 Ready"까지 사람 손 없이 이어지게 만들고, 구간별 시간을 재고, 일부러 망가뜨려 보았다. 앞서 만든 GitOps(`docs/GITOPS.md`)에서는 이미지 태그를 사람이 커밋했다. 이번에는 CI가 그 커밋을 만든다. 숫자는 모두 `results/cicd/`의 파일에서 가져왔고, 원인을 확인하지 못한 것은 "원인 미확인"으로 적었다.

환경: 맥(Apple Silicon, 메모리 16GB), Docker 29.8.2, kind v0.33.0(Kubernetes v1.37.0), Jenkins 2.580.3(LTS, JDK 21), Gitea 1.22.6, ArgoCD v3.6.3, Maven 3.9.9, Java 21, Spring Boot 3.5.16. Trivy는 `aquasec/trivy:latest` 이미지를 썼다(버전을 고정하지 않았다). 가상 데이터를 쓰는 학습용 앱이다.

## 1주차: 요구사항 · 구성 · Jenkins 파이프라인

### 요구사항

| 코드 | 요구 | 확인 방법 |
|---|---|---|
| C1 | 소스 푸시가 Jenkins 빌드를 자동으로 깨운다 | Gitea 웹훅 → Jenkins |
| C2 | 단위(통합) 테스트가 실패하면 이미지·배포가 만들어지지 않는다 | 망가뜨리기 1 |
| C3 | 이미지 태그는 커밋 SHA(8자리)다 | 레지스트리 태그 목록 |
| C4 | CI가 GitOps 매니페스트의 `newTag`를 커밋하고, 배포는 ArgoCD만 한다 (파이프라인은 클러스터에 접근하지 않는다) | Jenkinsfile, 커밋 이력 |
| C5 | 소스 커밋 → 새 파드 Ready 시간을 3회 이상 잰다 | 2주차 표 |
| C6 | 잘못된 태그가 들어가도 서비스가 끊기지 않고, `git revert`로 복구한다 | 망가뜨리기 2 |
| C7 | 이미지 취약점 스캔(Trivy)이 푸시 앞 게이트다 | 3주차 |

### 아키텍처

```
개발자 push ─▶ Gitea(로컬 Git 서버, 13000)
                 │ 웹훅(push)                         │ 웹훅(push)
                 ▼                                     ▼
            Jenkins(18080)                        ArgoCD(kind, http 30081)
  Test(mvn clean test, 14개) → Build jar → Image(docker build, 태그=SHA8)
  → Scan(Trivy HIGH/CRITICAL 게이트) → Push(로컬 레지스트리 15050)
  → Update GitOps manifest: kustomization.yaml 의 newTag 를 SHA 로 바꿔 ci-bot 이 커밋·푸시
                                                       │ 동기화
                                                       ▼
                                       kind 클러스터(erp 네임스페이스): Deployment 롤링 업데이트
                                       이미지는 kind-registry:5000/mini-erp:<SHA8> 로 노드가 직접 당겨 감
```

- Jenkins와 Gitea, 레지스트리는 `cicd/docker-compose.yml`과 `cicd/scripts/bootstrap.sh`, kind 설정은 `cicd/kind-config.yaml`이다. Jenkins 설정은 JCasC(`cicd/jenkins/jenkins.yaml`)로 코드화했고 비밀값(관리자·Gitea 비밀번호, 웹훅 토큰)은 실행 때 무작위로 만들어 커밋하지 않는 `cicd/.env.local`에 둔다.
- 파이프라인은 선언형 `Jenkinsfile` 하나다. 이미지는 호스트 Docker 소켓을 Jenkins 컨테이너에 연결해 빌드한다(Docker-outside-of-Docker).
- 푸시는 호스트에서 본 주소(`localhost:15050`)로, 매니페스트에는 클러스터 안에서 본 같은 레지스트리 이름(`kind-registry:5000`)을 적는다.
- 태그 커밋이 다시 파이프라인을 깨우는 무한 루프는 "마지막 커밋 작성자가 ci-bot이면 건너뜀(NOT_BUILT)"으로 막았다.

### 대안 비교

| 결정 | 고른 것 | 안 고른 것과 이유 |
|---|---|---|
| 배포 트리거 | CI가 Git에 태그를 커밋하고 ArgoCD가 당겨 감(GitOps) | CI가 `kubectl apply`로 직접 배포: 클러스터 자격증명이 CI에 들어가고, 클러스터 상태가 Git과 어긋난다. |
| 이미지 태그 갱신 | Jenkinsfile에서 `sed`로 `newTag` 한 줄 교체 후 커밋 | Argo CD Image Updater: 시도하지 않았다. 직접 커밋하면 태그 변경이 Git 이력에 남고 코드 리뷰와 같은 경로로 다룰 수 있다. |
| 이미지 전달 | 로컬 레지스트리(`registry:2`)를 kind 노드가 읽음 | `kind load docker-image`: 이전 GitOps에서 썼다. 노드마다 이미지를 직접 밀어 넣어야 하고, "레지스트리에 푸시한다"는 실제 흐름과 다르다. |
| Git 서버 | 로컬 Gitea | GitLab을 직접 쓰면 Jenkins 컨테이너에 GitLab 토큰을 줘야 한다. 이 맥의 푸시 인증은 키체인에 있어서 컨테이너에 넘기지 않았다. 최종 결과물은 GitLab에 올렸다. |
| 웹훅 | Gitea → Jenkins(Generic Webhook Trigger), Gitea → ArgoCD | 폴링: 아래 실측처럼 ArgoCD 폴링은 4분 넘게 걸렸다. Jenkins 기본 빌드 토큰 URL은 CSRF crumb을 요구해 403이었고, 웹훅 플러그인으로 바꿨다. |

### GitLab CI와 Jenkins: 역할을 어디에 두었나

이 저장소에는 GitLab CI 정의가 이미 있다(`feat/batch-ci`: 빌드·테스트·커버리지·수동 벤치, `feat/security`: 테스트 + 시크릿 스캔(gitleaks) + SAST(semgrep) + 의존성 스캔(trivy fs)). 이번 작업에서는 GitLab CI를 새로 돌리지 않았고, 파이프라인 정의를 읽고 비교한 것이다.

| 구분 | GitLab CI (기존 정의) | Jenkins (이번에 만듦) |
|---|---|---|
| 실행 위치 | GitLab 공유 러너(원격, 컨테이너) | 맥의 Docker. 로컬 Docker 소켓과 kind 레지스트리에 닿는다 |
| 맡긴 일 | 커밋마다 테스트, 커버리지, 소스·의존성 보안 검사(코드 품질 게이트) | 테스트 → 이미지 → 이미지 스캔 → 레지스트리 → GitOps 태그 커밋(배포 경로) |
| 이렇게 나눈 이유 | 원격 러너는 이 맥의 로컬 레지스트리와 kind에 접근할 수 없다. 반대로 소스 검사는 어디서 돌려도 같다 | 이미지를 만들어 클러스터가 당겨 갈 수 있는 곳에 올리려면 로컬 Docker가 필요하다 |
| 겹치는 부분 | 테스트(양쪽에서 돈다), Trivy(GitLab은 `fs`로 pom, Jenkins는 `image`로 이미지 전체) | |
| 한계 | | 로컬 단일 인스턴스, 에이전트 분리 없음, 파이프라인 정의는 SCM에서 읽지만 Jenkins 자체 설정은 JCasC에 의존 |

실제 운영이라면 한 가지 CI로 모으는 편이 관리 비용이 작다. 이번에는 "맥에서 안정적으로 돌고 로컬 클러스터에 닿는 것"과 "원격 러너에서 소스 검사를 하는 것"을 나눠 쓰는 구성을 택했다. 같은 이유로 GitLab CI가 만든 이미지를 Jenkins가 받아 배포하는 연동은 만들지 않았다.

### 실측(1주차 파이프라인)

- 빌드 #2(첫 성공): 테스트 14개 통과, jar, 이미지, 푸시, 태그 커밋까지 성공.
- 이후 게이트 추가 전 파이프라인 실행 시간은 30.4~31.7초(2주차 표의 `pipeline_run`), 게이트 추가 후 35.0~35.8초.
- 테스트는 `mvn clean test`로 14개이고 모두 H2 인메모리 통합 테스트다.

### 막힌 점과 해결

- 웹훅이 403: 빌드 토큰 URL이 CSRF crumb을 요구해서였다. Generic Webhook Trigger 플러그인으로 바꿨다.
- 이미지 빌드가 `COPY target/mini-erp-0.1.0.jar` 실패: 도커 구버전 빌더가 `.dockerignore`의 `target/`을 적용했다. jar 하나만 담은 빌드 컨텍스트 디렉터리를 만들어 빌드한다.
- 측정 스크립트가 CI의 태그 커밋을 받지 않은 채 푸시해 거절되는 일이 두 번 있었다. 시작 전에 Jenkins와 ArgoCD가 유휴인지 기다리고, 푸시 실패는 시험 무효로 끝내도록 고쳤다.

### 얻은 점

배포 버전이 Git의 한 줄(`newTag`)로 정해지면 "무엇이 언제 배포됐나"는 `git log`가 답한다. 롤백도 같은 경로(`git revert`)다.

### 면접 꼬리질문

1. 왜 CI가 직접 배포하지 않고 Git에 태그를 커밋하나? → 클러스터 자격증명을 CI에 두지 않고, 배포 이력이 Git에 남고, 클러스터 변경이 Git과 어긋나면 ArgoCD가 되돌린다.
2. 태그를 `latest`로 안 하고 SHA로 한 이유는? → 같은 태그가 다른 이미지를 가리키지 않는다. 배포된 이미지가 어느 커밋인지 바로 안다.
3. CI가 만든 커밋이 CI를 다시 깨우지 않게 하려면? → 작성자가 ci-bot이면 건너뛰게 했다(경로 필터나 `[skip ci]`도 가능). 이 방식은 작성자를 위장하면 우회된다(망가뜨리기 2에서 일부러 이용).
4. Jenkins를 코드로 관리한 방법은? → JCasC로 사용자·자격증명·잡 정의를, Jenkinsfile로 파이프라인을 코드화했다.

### 세미나용 1분 설명

"소스를 푸시하면 Jenkins가 테스트하고 이미지를 커밋 SHA 태그로 만들어 레지스트리에 올립니다. 그다음 GitOps 저장소의 이미지 태그 한 줄을 바꿔 커밋하고, 배포는 ArgoCD가 합니다. 그래서 파이프라인은 클러스터에 접근하지 않습니다. 롤백은 그 커밋을 git revert 하면 됩니다."

### 회상 질문 5개

<details><summary>1. (개념) GitOps에서 CI와 CD의 경계는?</summary>

CI는 이미지를 만들고 Git에 태그를 커밋하는 데까지. 클러스터에 반영하는 것은 Git을 보고 당겨 가는 ArgoCD다.
</details>

<details><summary>2. (왜) 이미지 태그를 커밋 SHA로 하는 이유는?</summary>

태그가 불변이고 어느 소스에서 나온 이미지인지 추적된다. latest는 같은 이름이 다른 이미지를 가리킬 수 있다.
</details>

<details><summary>3. (트레이드오프) Gitea 대신 GitLab을 직접 쓰면 무엇이 달라지나?</summary>

실제 서비스에 가깝지만 Jenkins 컨테이너에 GitLab 토큰을 줘야 한다. 이번에는 토큰을 컨테이너에 넣지 않으려고 로컬 Gitea를 썼다.
</details>

<details><summary>4. (장애 상황) 태그 커밋이 파이프라인을 다시 깨우면?</summary>

무한 루프가 된다. 마지막 커밋 작성자가 ci-bot이면 빌드를 건너뛰게 했다.
</details>

<details><summary>5. (내 프로젝트) Jenkins가 호스트 Docker로 이미지를 만드는 방식의 위험은?</summary>

도커 소켓을 컨테이너에 주면 호스트 전체 Docker 권한을 주는 셈이다. 로컬 실습이라 감수했고 운영에서는 별도 빌더(Kaniko, BuildKit 데몬 등)를 써야 한다.
</details>

## 2주차: 매니페스트 태그 자동 커밋과 ArgoCD 동기화, 시간 측정

### 요구사항

C4, C5. 소스 푸시 시각을 0으로 두고 구간별 시각을 1초 간격으로 관찰한다(`cicd/scripts/measure_e2e.py`). 시각은 Jenkins API, Gitea 커밋 시각, 파드 `creationTimestamp`와 Ready 조건 전환 시각을 쓰고, 쿠버네티스·Gitea 시각의 해상도는 1초다. 매 시험마다 `/actuator/info`의 `app.release` 값이 새 값으로 바뀐 것까지 확인해 새 코드가 실제로 떴는지 봤다.

### 실측

소스 푸시 → 새 파드 Ready(초). 웹훅 2개 연결 상태.

| 실행 | 푸시→Jenkins 시작 | 파이프라인 | 태그 커밋→파드 생성 | 파드 생성→Ready | 합계 | 비고 |
|---|---|---|---|---|---|---|
| m1 | 25.5 | 31.7 | 4.0 | 10.0 | 69.7 | 게이트 추가 전 |
| m2 | 8.0 | 30.4 | 2.0 | 6.0 | 45.7 | 게이트 추가 전 |
| m3 | 6.2 | 30.9 | 2.0 | 6.0 | 43.8 | 게이트 추가 전 |
| g1 | 6.3 | 35.0 | 1.0 | 6.0 | 47.9 | Trivy 게이트 있음 |
| g2 | 6.9 | 35.8 | 3.0 | 5.0 | 49.5 | Trivy 게이트 있음 |
| g3 | 7.7 | 35.4 | 2.0 | 6.0 | 50.3 | Trivy 게이트 있음 |

- 게이트 없음 중앙값 45.7초, 게이트 있음 중앙값 49.5초. 게이트가 파이프라인에 약 4~5초를 더했다.
- 태그 커밋 → Ready는 7~14초다(웹훅 사용 시).
- m1의 푸시 → Jenkins 시작 25.5초가 다른 실행(6~8초)보다 길었던 이유는 확인하지 못했다(원인 미확인).
- ArgoCD 웹훅을 끄고 기본 폴링(3분 주기)에 맡긴 1회(p1): 태그 커밋 → 파드 생성 245.0초, 합계 291.0초. 웹훅이 이 구간을 245초에서 1~4초로 줄였다. 폴링은 1회뿐이라 분포는 모른다.
- 처음 시험한 한 번(r0)은 결과 파일이 사라져 표에서 뺐다(당시 출력의 합계는 53.7초).
- 6회 모두 `/actuator/info`가 새 릴리스 값을 돌려줬다.

### 대안 비교

| 문제 | 고른 것 | 대안과 한계 |
|---|---|---|
| ArgoCD 반영 지연 | Git 웹훅 | 폴링 주기 단축(`timeout.reconciliation`): 시도하지 않았다. 폴링은 저장소가 많아지면 부하가 늘어난다. |
| 태그 커밋 경합 | 순차 실행(`disableConcurrentBuilds`) + 푸시 전 rebase | 동시 빌드를 허용하면 두 CI 커밋이 서로의 태그를 덮을 수 있다. |
| 롤아웃 방식 | RollingUpdate `maxUnavailable: 0` | 새 파드가 Ready가 되기 전에는 기존 파드를 내리지 않는다. |

### 막힌 점과 해결

- 연속 측정에서 내가 CI의 태그 커밋을 받지 않은 채 푸시해 거절된 적이 있다(시험 무효). 시작 전 유휴 대기와 푸시 결과 확인을 넣었다.
- 측정 스크립트가 `git add -A`로 결과 파일까지 커밋해 버린 적이 있어, 커밋 대상을 `application.yml` 하나로 제한했다.

### 얻은 점

배포 시간의 대부분은 웹훅이 연결된 뒤에는 CI 파이프라인(약 35초)이다. CD 구간은 10초 안팎이라, 더 줄이려면 테스트와 이미지 빌드를 봐야 한다.

### 면접 꼬리질문

1. 커밋부터 Ready까지 얼마나 걸렸고 어디가 병목인가? → 웹훅 연결 후 43.8~50.3초, 그중 파이프라인이 약 35초다. 폴링이면 ArgoCD 구간이 245초였다.
2. 웹훅이 없으면? → ArgoCD가 3분마다 Git을 확인한다. 이번 1회 측정에서 태그 커밋 후 파드 생성까지 245초였다.
3. 왜 `/actuator/info`로 확인했나? → 새 파드가 Ready인 것과 새 코드가 떠 있는 것은 다르다. 릴리스 값이 바뀐 것까지 봤다.
4. 파드 Ready까지 6~10초인 이유는? → 이 이미지는 JVM 시작이 빠르게 끝났다. 그 이상은 분석하지 않았다.

### 세미나용 1분 설명

"소스를 푸시한 시각부터 새 파드가 Ready가 될 때까지 6번 쟀습니다. 웹훅을 연결하면 44~50초, 그중 파이프라인이 35초입니다. ArgoCD가 폴링하게 두면 같은 변경이 291초 걸렸습니다. 병목은 폴링 주기였고, 웹훅으로 4분이 줄었습니다."

### 회상 질문 5개

<details><summary>1. (개념) ArgoCD가 Git 변경을 감지하는 두 방식은?</summary>

폴링(기본 3분)과 웹훅. 웹훅은 푸시 이벤트로 바로 갱신을 요청한다.
</details>

<details><summary>2. (왜) 동시 빌드를 막은 이유는?</summary>

두 파이프라인이 같은 `newTag` 줄을 서로 덮어쓰거나 푸시가 거절될 수 있다.
</details>

<details><summary>3. (트레이드오프) 웹훅과 폴링의 차이는?</summary>

웹훅은 빠르지만 Git 서버에서 ArgoCD로 가는 네트워크 경로와 설정이 필요하다. 폴링은 단순하지만 지연이 크다.
</details>

<details><summary>4. (장애 상황) 새 파드가 Ready인데 옛 코드가 떠 있을 수 있나?</summary>

태그가 같은 이미지를 가리키거나 캐시된 이미지를 쓰면 가능하다. 그래서 릴리스 값을 직접 확인했다.
</details>

<details><summary>5. (내 프로젝트) 6회 측정에서 가장 느린 구간은?</summary>

웹훅 사용 시 Jenkins 파이프라인(30~36초). 폴링 1회에서는 ArgoCD 반영 대기 245초.
</details>

## 3주차: 망가뜨리기 · Trivy 게이트

### 망가뜨리기 1: 테스트가 실패하면 배포되지 않는다

일부러 실패하는 테스트(`DeployGateTest`)를 푸시했다(`cicd/scripts/break_test.sh`, 결과 `break1_test_failure.txt`).

| 항목 | 전 | 후 |
|---|---|---|
| 빌드 | | #24 FAILURE (푸시 후 35초) |
| 빌드 단계 | | Test에서 실패, jar·이미지·스캔·푸시·태그 커밋 단계는 모두 skipped |
| 레지스트리 태그 | 11개 | 11개 |
| 배포 이미지 | `b8713763` | `b8713763`(그대로) |
| Gitea head | CI 커밋 | 내 커밋(`b9f2b637`)뿐, ci-bot 커밋 없음 |

복구는 그 커밋을 `git revert`해서 푸시했다. 빌드 #25가 돌아 배포까지 갔지만 결과가 UNSTABLE이었다. 지운 테스트의 옛 surefire 리포트가 워크스페이스에 남아 junit 단계가 실패로 읽어서다. 테스트 단계를 `clean test`로 바꾸다가 주석이 닫는 중괄호를 가려 Jenkinsfile 문법 오류(빌드 #27, 111ms에 FAILURE)를 냈고, 고친 뒤 빌드 #28이 SUCCESS(35.7초)였다.

### 망가뜨리기 2: 잘못된 이미지 태그와 git revert 롤백

CI가 존재하지 않는 태그(`0000dead`)를 매니페스트에 커밋한 상황을 만들었다(`cicd/scripts/break_tag.py`, 결과 `break2_bad_tag_revert.json`·`.log`). 이 커밋이 파이프라인을 다시 깨워 태그를 덮어쓰지 않도록 작성자를 ci-bot으로 두었다.

| 항목 | 결과 |
|---|---|
| 푸시 후 새 파드 생성 | 3.5초(ContainerCreating) |
| 90초 시점 새 파드 | `ImagePullBackOff`, Ready 아님 |
| 90초 시점 기존 파드 | `Running`, Ready(`maxUnavailable: 0`) |
| 90초 시점 ArgoCD | Synced, Progressing(Degraded가 아니다. Degraded로 바뀌는 시점은 확인하지 못했다) |
| 서비스 가용성(0.5초 간격 readiness 호출) | 잘못된 태그 구간 176회 모두 성공, 전체 실패 0회 |
| `git revert` 푸시 → 기존 이미지 1개 파드 Healthy | 4.7초 |

앞선 실행 1회에서는 revert 푸시 후 3.6초였다(그 실행은 대기 사유 기록이 없어 표에서 뺐다). 어느 쪽이든 revert 푸시와 웹훅이 있으면 5초 안팎에 복구됐다. 시험 시나리오는 "새 파드가 아예 못 뜨는" 경우라 기존 파드가 계속 서비스했다. 앱이 뜨긴 하지만 잘못 동작하는 경우의 롤백은 시험하지 않았다.

### Trivy 이미지 스캔 게이트

`Jenkinsfile`의 `Scan (Trivy gate)` 단계가 푸시 앞에서 `HIGH,CRITICAL`, 수정본이 있는 취약점이 하나라도 있으면 파이프라인을 멈춘다(`--ignore-unfixed --exit-code 1`). JSON 리포트는 빌드 산출물로 남긴다. 예외는 사유와 만료일이 있는 `.trivyignore`로만 둔다.

| 빌드 | 이미지 | 결과 | 결과 |
|---|---|---|---|
| #20 | Boot 3.4.1, 베이스 `21-jre`(Ubuntu 26.04) | FAILURE(게이트) | OS 5건, jar 44건(HIGH 34, CRITICAL 10), 베이스의 Go 바이너리 4건 |
| #21 | Boot 3.5.16과 의존성 핀(tomcat, jackson, postgresql) | FAILURE(게이트) | OS 5건(apt, curl, brotli), jar 2건(spring-webmvc CRITICAL 2) |
| #22 | 베이스를 `21-jre-noble`(Ubuntu 24.04)로, `.trivyignore` 적용 | SUCCESS, 35.0초 | 0건 |

- #20, #21은 푸시 단계가 skipped라 레지스트리에 이미지가 올라가지 않았고 배포도 일어나지 않았다.
- OS 5건은 `apt-get upgrade`로 고치려 했으나 "0 upgraded"였다(당시 패키지 저장소에 수정본이 올라와 있지 않았던 것으로 보이며 원인 미확인). 베이스 이미지를 LTS 24.04로 바꾸니 같은 스캔에서 0건이었다.
- spring-webmvc 2건은 수정본이 Spring Framework 7.0.9뿐이라 이 앱의 Boot 3.x 계열에서는 올릴 수 없다. 이 앱은 JSON REST만 쓰고 뷰 렌더링(XsltView, SSE)이 없다(`src/main`에서 해당 코드 검색 결과 없음). 그 사유를 `.trivyignore`에 적고 만료일(2027-02-28)을 두었다. 만료일이 지나면 다시 걸린다.
- 이미지 스캔이 jar 의존성까지 보는 것을 확인했다(`app/app.jar` 대상). 스캔 단계는 파이프라인에 4~5초를 더했다(2주차 표).

### 대안 비교

| 문제 | 고른 것 | 대안과 한계 |
|---|---|---|
| 스캔 시점 | 이미지 푸시 앞(이미지 전체) | GitLab CI의 `trivy fs`(pom만): 빠르지만 베이스 이미지·OS 패키지는 못 본다. 둘을 같이 두는 것이 낫다. |
| 예외 처리 | `.trivyignore` + 사유 + 만료일 | 스캔을 끄거나 심각도를 낮추면 구멍이 조용히 생긴다. |
| 롤백 | `git revert` + 웹훅 | ArgoCD 앱 롤백 명령: 클러스터만 되돌리고 Git은 그대로라 selfHeal이 다시 덮는다. |

### 막힌 점과 해결

- 처음엔 최신 태그 베이스 이미지(Ubuntu 26.04)에서 `apt-get upgrade`로 고치려 했으나 수정본이 안 올라와 있었다. LTS 태그로 베이스를 바꿨다.
- `.trivyignore`를 Trivy 컨테이너에 전달하려면 호스트 경로를 마운트해야 하는데 Jenkins가 컨테이너라 호스트 경로를 모른다. 이름 있는 볼륨에 표준입력으로 복사해 전달했다.
- 롤백 시험에서 스크립트의 파일 쓰기와 push 실패가 겹쳐 두 번 다시 했다(위 1·2주차 막힌 점).

### 얻은 점

- 게이트는 "한 번 통과"가 아니라 "깨지면 멈춤"이다. 의존성을 올려도 OS 패키지나 베이스 이미지가 따로 걸렸다. 한 도구가 모든 층을 보지 않는다는 것을 겪었다.
- 롤백이 쉬우려면 롤백 수단이 정상 배포와 같은 경로여야 한다(Git).

### 면접 꼬리질문

1. 테스트가 실패하면 배포가 막히는 걸 어떻게 확인했나? → 일부러 실패하는 테스트를 푸시해, 이후 단계가 모두 skipped이고 레지스트리 태그 수와 배포 이미지, Gitea head가 그대로인 것을 봤다.
2. 잘못된 태그를 배포하면 서비스가 끊기나? → `maxUnavailable: 0`이라 새 파드가 Ready가 되기 전에는 기존 파드를 내리지 않았다. 0.5초 간격 호출 176회가 모두 성공했다.
3. 롤백은 어떻게 했나? → 그 커밋을 `git revert`해 푸시. 웹훅이 있으면 5초 안팎에 복구됐다.
4. Trivy에서 고칠 수 없는 취약점이 나오면? → 사유와 만료일을 적은 예외로 두고, 사유는 코드 검색으로 근거를 남긴다. 만료되면 다시 걸린다.
5. 게이트가 파이프라인 시간에 미치는 영향은? → 약 4~5초(중앙값 45.7초 → 49.5초).

### 세미나용 1분 설명

"파이프라인을 일부러 세 번 망가뜨렸습니다. 테스트를 깨면 이미지도 배포도 만들어지지 않습니다. 존재하지 않는 태그를 커밋하면 새 파드는 ImagePullBackOff지만 기존 파드가 계속 응답해서 0.5초 간격 호출 176회가 모두 성공했고, git revert 푸시 5초 만에 정상으로 돌아왔습니다. 그리고 Trivy를 푸시 앞 게이트로 걸었더니 처음 이미지는 취약점 53건으로 막혔고, 의존성과 베이스 이미지를 고쳐 통과시켰습니다."

### 회상 질문 5개

<details><summary>1. (개념) `--ignore-unfixed`의 의미는?</summary>

아직 수정본이 없는 취약점은 결과에서 뺀다. 고칠 수 있는 것만 게이트로 막는다.
</details>

<details><summary>2. (왜) 롤백을 ArgoCD 명령이 아니라 git revert로 한 이유는?</summary>

원하는 상태의 원본은 Git이다. 클러스터만 되돌리면 selfHeal이 Git 상태로 다시 덮는다.
</details>

<details><summary>3. (트레이드오프) 베이스 이미지 태그를 LTS(noble)로 고정하면?</summary>

수정본이 먼저 올라오는 안정 계열이라 스캔이 깨끗했다. 대신 새 버전을 직접 올려야 한다.
</details>

<details><summary>4. (장애 상황) 새 파드가 이미지를 못 당길 때 서비스가 끊기지 않은 이유는?</summary>

`maxUnavailable: 0`이라 새 파드가 Ready가 되기 전에는 기존 파드를 내리지 않는다.
</details>

<details><summary>5. (내 프로젝트) `.trivyignore`의 두 항목이 허용된 근거는?</summary>

수정본이 Boot 4 계열(Spring 7.0.9)뿐이고, 이 앱은 해당 기능(XsltView, SSE 뷰 렌더링)을 쓰지 않는다. 만료일 2027-02-28.
</details>

## 한계

- 로컬 단일 노드 kind, 단일 Jenkins, 단일 시험 환경이다. 처음 시험한 1회(r0)를 제외하고 웹훅 연결 상태 6회, 폴링 1회를 쟀다. 분포는 모른다.
- Git 서버가 로컬 Gitea다. GitLab과 GitLab 러너의 지연, 인증, 웹훅 실패 시나리오는 보지 않았다.
- GitLab CI는 새로 돌리지 않았다. 역할 분담은 정의 파일을 읽고 비교한 것이다.
- 이미지 빌드가 호스트 Docker 소켓에 의존한다. 운영에서는 쓸 수 없는 구성이다.
- 롤백 시험은 새 파드가 못 뜨는 경우뿐이다. 떠서 오동작하는 경우는 readiness와 메트릭 기반 자동 롤백이 필요하고 이번에는 시도하지 않았다.
- Trivy는 `latest` 이미지를 썼고 취약점 DB는 시험 시점 기준이다.
- 이 앱에는 통합 테스트만 있고 순수 단위 테스트는 없다(14개).
- Jenkins에는 이미지 서명, SBOM, 승인 단계가 없다.

## 재현

```bash
cicd/scripts/bootstrap.sh                       # 레지스트리, kind, Gitea, Jenkins (비밀값은 cicd/.env.local 에 생성)
# Gitea 에 ci-bot 계정과 mini-erp 저장소를 만들고 이 브랜치를 푸시, 웹훅 2개 등록(Jenkins 빌드 토큰 URL, ArgoCD /api/webhook)
# ArgoCD 는 공식 릴리스의 install.yaml(v3.6.3)을 argocd 네임스페이스에 적용하고, cicd/argocd-application.yaml 을 적용
python3 cicd/scripts/measure_e2e.py g1          # 소스 푸시 → Ready 시간
cicd/scripts/break_test.sh                      # 망가뜨리기 1
python3 cicd/scripts/break_tag.py               # 망가뜨리기 2
```
