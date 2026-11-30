#!/usr/bin/env bash
# 망가뜨리기 2: LimitNOFILE=200 에서 유휴 연결을 늘려 가며 파일 디스크립터를 소진시킨다.
mkdir -p /etc/systemd/system/erp.service.d
pid() { systemctl show -p MainPID --value erp; }
restart_with() { # limit
  printf '[Service]\nLimitNOFILE=%s\n' "$1" > /etc/systemd/system/erp.service.d/nofile.conf
  systemctl daemon-reload; systemctl reset-failed erp 2>/dev/null; systemctl restart erp
  until curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1; do sleep 0.5; done; sleep 2
}
attack() { # N: 유휴 TCP 연결 N 개를 14초 동안 연 채로 새 요청이 처리되는지 본다
  ( ulimit -n 8192; for i in $(seq 1 $1); do exec {f}<>/dev/tcp/127.0.0.1/18480 2>/dev/null || break; done; sleep 14 ) &
  H=$!; sleep 5
  P=$(pid)
  fds=$(ls /proc/$P/fd 2>/dev/null | wc -l)
  est=$(ss -tan state established '( sport = :18480 )' | tail -n +2 | wc -l)
  r=$(curl -s -m 4 -o /dev/null -w "%{http_code}" http://127.0.0.1:18480/actuator/health); [ "$r" = 000 ] && r="실패(시간 초과/거절)"
  echo "연결 $1개 → 앱 fd=${fds} 연결(established)=${est} 새 요청=$r"
  wait $H 2>/dev/null; sleep 22
}
echo "## A. LimitNOFILE=200"
restart_with 200
P=$(pid); echo "limits: $(grep -i 'open files' /proc/$P/limits)  유휴 시 fd=$(ls /proc/$P/fd | wc -l)"
for n in 50 100 150 250; do attack $n; done
echo "--- 진단: journal 의 오류 줄"; journalctl -u erp --no-pager -o cat --since "-3min" | grep -iE "Too many open files|accept failed" | sort | uniq -c | head -3 | cut -c1-170
echo "--- 진단: fd 종류 상위(lsof)"; lsof -p $(pid) 2>/dev/null | awk 'NR>1 {print $5}' | sort | uniq -c | sort -rn | head -4
echo "--- 복구: LimitNOFILE=65536 + 재시작"
t0=$(date +%s%N); restart_with 65536; echo "복구 소요: $(( ($(date +%s%N) - t0) / 1000000 ))ms, limits: $(grep -i 'open files' /proc/$(pid)/limits)"
echo "## B. LimitNOFILE=65536 에서 같은 공격"
for n in 250 1000; do attack $n; done
rm -f /etc/systemd/system/erp.service.d/nofile.conf; systemctl daemon-reload; systemctl restart erp
