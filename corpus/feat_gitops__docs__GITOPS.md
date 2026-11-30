# GitOps: ArgoCD로 Git 커밋을 배포로 만들기

kind 클러스터(erp-gitops)에 ArgoCD v3.6.3을 설치하고, 이 저장소의 `gitops/apps/mini-erp`를 Application으로 연결했다. 아래 동작은 2026-11-27에 직접 돌려 확인한 것만 적었다.

## 구성

- `gitops/apps/mini-erp/`: kustomize 매니페스트(namespace, Postgres StatefulSet, 앱 Deployment·Service). 배포 버전은 `kustomization.yaml`의 `images.newTag` 한 줄이다.
- `gitops/argocd/application.yaml`: `feat/gitops` 브랜치의 위 경로를 `erp` 네임스페이스에 동기화한다. `automated.prune`, `automated.selfHeal`을 켰다.
- `gitops/kind-config.yaml`: 단일 노드 kind 설정(앱은 127.0.0.1:18081).

실행 순서는 이렇다.

```bash
kind create cluster --config gitops/kind-config.yaml
docker tag mini-erp:k8s mini-erp:v1 && docker tag mini-erp:k8s mini-erp:v2
kind load docker-image mini-erp:v1 mini-erp:v2 --name erp-gitops
kubectl create namespace argocd
kubectl apply -n argocd --server-side --force-conflicts -f https://raw.githubusercontent.com/argoproj/argo-cd/v3.6.3/manifests/install.yaml
kubectl apply -f gitops/argocd/application.yaml
```

## 확인한 동작

| 시험 | 방법 | 결과 |
|---|---|---|
| 최초 동기화 | Application 적용 | 약 1분 뒤 Synced, 앱 Healthy로 바뀜. 앱 /actuator/health UP |
| 태그 변경 롤아웃 | newTag v1을 v2로 바꿔 푸시, 수동 새로고침 없이 대기 | 푸시 후 2분 7초에 Deployment 이미지가 v2로 바뀌고 RollingUpdate 완료. 기본 폴링 주기(3분)에 걸린 시간이다 |
| 잘못된 배포 | 없는 태그 v3-bad를 푸시 | 새 파드는 ErrImagePull. maxUnavailable 0이라 기존 v2 파드가 계속 응답했고(health UP) 서비스는 끊기지 않았다 |
| Git revert 롤백 | `git revert`로 커밋을 되돌려 푸시 | 약 40초 뒤 v2로 복귀, ErrImagePull 파드 정리, Healthy. 이때는 수동 hard refresh를 썼다 |
| selfHeal(수정 되돌림) | `kubectl scale --replicas=3` | 25초 안에 replicas가 1로 돌아옴 |
| selfHeal(삭제 복구) | `kubectl delete svc mini-erp` | 20초 안에 Service가 다시 생김 |

## 한계

- v1과 v2는 같은 이미지(`mini-erp:k8s`)에 태그만 둘로 붙인 것이다. 롤아웃은 새 ReplicaSet이 만들어지는 것으로 확인했고, 동작이 달라지는지는 보지 않았다.
- GitLab CI에서 이미지를 빌드해 태그를 자동 갱신하는 흐름은 만들지 않았다. 지금은 태그를 사람이 커밋한다.
- 이미지는 `kind load`로 넣은 로컬 이미지다. 레지스트리에 푸시하지 않았다.
- Secret이 Git에 평문(stringData)으로 있다. 실습용이며 운영이라면 Sealed Secrets나 External Secrets가 필요하다.
- 롤백 시험의 새로고침은 수동(annotation hard refresh)이었다. 웹훅은 연결하지 않았다.
- 앱 파드가 첫 기동에서 재시작을 4회 했다. 원인(DB 준비 대기 추정)은 확인하지 않았다.
