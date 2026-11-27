#!/bin/sh
# 맥 전체 측정 순서. 구성을 바꿀 때마다 파드를 새로 띄우고 30초 워밍업(결과는 warmup- 접두로 보관)한 뒤 60초씩 3회 잰다.
cd "$(dirname "$0")/.."
cfg() { # cpu pool replicas
  kubectl -n erp patch deploy mini-erp --type=json -p "[{\"op\":\"replace\",\"path\":\"/spec/template/spec/containers/0/resources/limits/cpu\",\"value\":\"$1\"}]" >/dev/null
  kubectl -n erp patch cm erp-config --type=merge -p "{\"data\":{\"DB_POOL\":\"$2\"}}" >/dev/null
  kubectl -n erp scale deploy mini-erp --replicas=$3 >/dev/null
  kubectl -n erp rollout restart deploy mini-erp >/dev/null
  kubectl -n erp rollout status deploy mini-erp --timeout=300s
  sleep 20
  echo "CFG cpu=$1 pool=$2 replicas=$3 $(date -u +%T)"
}
# 앱 BASE 는 Service(NodePort) 경유라 파드가 둘이면 부하가 나뉜다.
runset() { # label scenario strategy
  loadtest/measure.sh "warmup-$1" $2 30 30s $3 >/dev/null
  for i in 1 2 3; do sleep 10; loadtest/measure.sh "$1-run$i" $2 30 60s $3; done
}
cfg 1 20 1; runset base-cpu1-pool20x1 mixed CONDITIONAL
for s in CONDITIONAL PESSIMISTIC OPTIMISTIC; do runset hot-$s hot $s; done
cfg 2 20 1; runset cpu2-pool20x1 mixed CONDITIONAL
cfg 1 10 1; runset cpu1-pool10x1 mixed CONDITIONAL
cfg 1 40 1; runset cpu1-pool40x1 mixed CONDITIONAL
cfg 1 10 2; runset cpu1-pool10x2 mixed CONDITIONAL
cfg 1 20 2; runset cpu1-pool20x2 mixed CONDITIONAL
cfg 1 40 2; runset cpu1-pool40x2 mixed CONDITIONAL
echo ALLDONE
