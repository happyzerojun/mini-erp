#!/usr/bin/env bash
# CPUQuota 를 바꿔 가며 같은 부하(RATE)를 건다. cpu.stat 의 throttled(제한으로 멈춘 시간)도 읽는다.
cd "$(dirname "$0")/.."
n=0; C=erp-linuxops; RATE="${1:-1500}"
cg() { docker exec $C bash -c 'echo /sys/fs/cgroup$(systemctl show -p ControlGroup --value erp)'; }
# 콜드 JVM 의 JIT 부담이 섞이지 않게 먼저 워밍업(기록 안 함)하고, 200% 는 처음과 마지막에 두 번 잰다
docker exec $C systemctl set-property --runtime erp CPUQuota=200%
RATE=800 k6 run --quiet scripts/cpuquota.js >/dev/null 2>&1; RATE=800 k6 run --quiet scripts/cpuquota.js >/dev/null 2>&1
for q in 200 50 25 100 200; do
  docker exec $C systemctl set-property --runtime erp CPUQuota=${q}%
  sleep 2
  P=$(cg)
  before=$(docker exec $C bash -c "grep -E 'usage_usec|nr_throttled|throttled_usec' $P/cpu.stat | tr '\n' ' '")
  RATE=$RATE k6 run --quiet --summary-export=results/k6_cpuquota_${q}_$((++n)).json scripts/cpuquota.js >/dev/null 2>&1
  after=$(docker exec $C bash -c "grep -E 'usage_usec|nr_throttled|throttled_usec' $P/cpu.stat | tr '\n' ' '")
  python3 - "${q}_$n" "$before" "$after" <<'PY'
import json, sys, re
q, b, a = sys.argv[1:4]
g = lambda s: dict((k, int(v)) for k, v in re.findall(r'(\w+) (\d+)', s))
b, a = g(b), g(a)
m = json.load(open(f"results/k6_cpuquota_{q}.json"))["metrics"]
d = m["http_req_duration"]
print(f"CPUQuota={q.split(chr(95))[0]}% (run {q.split(chr(95))[1]}) | 달성 {m['http_reqs']['rate']:.0f} req/s | p50 {d['med']:.1f} p95 {d['p(95)']:.1f} p99 {d['p(99)']:.1f} max {d['max']:.0f} ms | 실패율 {m['http_req_failed']['value']:.4f} | 놓친 반복 {m.get('dropped_iterations',{}).get('count',0)} | 앱 CPU 사용 {(a['usage_usec']-b['usage_usec'])/1e6:.1f}초(25초 중) | 제한으로 멈춘 구간 {a['nr_throttled']-b['nr_throttled']}회, {(a['throttled_usec']-b['throttled_usec'])/1e6:.1f}초")
PY
done
docker exec $C systemctl set-property --runtime erp CPUQuota=200%
