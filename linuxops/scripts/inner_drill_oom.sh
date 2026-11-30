#!/usr/bin/env bash
# 망가뜨리기 1: MemoryMax(300M) 가 JVM 힙(-Xms512m, AlwaysPreTouch)보다 작다. A: MemoryMax 만 / B: MemorySwapMax=0 추가
mkdir -p /etc/systemd/system/erp.service.d
cg() { echo /sys/fs/cgroup$(systemctl show -p ControlGroup --value erp); }
phase() { # label extra-lines
  echo "## $1"
  { echo "[Service]"; echo "MemoryMax=300M"; [ -n "$2" ] && echo "$2"; echo "ExecStart="; echo "ExecStart=/usr/bin/java -Xms512m -Xmx512m -XX:+AlwaysPreTouch -jar /opt/erp/app.jar --server.port=18480 --logging.file.name=/var/log/erp/app.log"; } > /etc/systemd/system/erp.service.d/oom.conf
  systemctl daemon-reload; systemctl reset-failed erp 2>/dev/null; dmesg -C 2>/dev/null; t0=$(date +%s%N)
  systemctl restart erp --no-block; healthy=no
  for i in $(seq 1 120); do curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1 && { healthy=yes; break; }; sleep 0.5; done
  echo "기동 후 응답까지: $healthy ($(( ($(date +%s%N) - t0) / 1000000 ))ms)"
  sleep 25
  echo "상태: $(systemctl show -p ActiveState -p SubState -p Result -p NRestarts erp | tr '\n' ' ')"
  echo "memory.events: $(cat $(cg)/memory.events 2>/dev/null | tr '\n' ' ')"
  echo "memory.max=$(cat $(cg)/memory.max 2>/dev/null) current=$(cat $(cg)/memory.current 2>/dev/null) swap.current=$(cat $(cg)/memory.swap.current 2>/dev/null) swap.max=$(cat $(cg)/memory.swap.max 2>/dev/null)"
  echo "응답 지연(5회, ms): $(for i in 1 2 3 4 5; do curl -s -m 5 -o /dev/null -w '%{time_total} ' http://127.0.0.1:18480/actuator/health | awk '{printf "%d ", $1*1000}'; done)"
  echo "journal(유닛) 관련 줄:"; journalctl -u erp --no-pager -o short-iso --since "-60sec" | grep -iE "oom|killed|Failed with result|start request repeated|start-limit" | head -6 | cut -c1-175
  echo "dmesg 관련 줄:"; dmesg | grep -iE "out of memory|oom-kill|Killed process" | head -3 | cut -c1-200
}
[ "$1" != "B" ] && phase "A. MemoryMax=300M 만 (스왑 제한 없음)" ""
phase "B. MemoryMax=300M + MemorySwapMax=0" "MemorySwapMax=0"
echo "## 복구: drop-in 제거 → reset-failed → 시작"
rm -f /etc/systemd/system/erp.service.d/oom.conf; systemctl daemon-reload; systemctl reset-failed erp 2>/dev/null; t1=$(date +%s%N); systemctl restart erp
until curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1; do sleep 0.3; done
echo "복구까지: $(( ($(date +%s%N) - t1) / 1000000 ))ms, 상태=$(systemctl is-active erp), memory.max=$(cat $(cg)/memory.max)"
