#!/usr/bin/env bash
echo "## 포트 점유 장애: 다른 프로세스가 18480 을 먼저 잡고 있는 상태에서 서비스를 시작한다"
systemctl stop erp; sleep 1
nc -l -p 18480 -k >/dev/null 2>&1 & SQ=$!
sleep 1
t0=$(date +%s)
systemctl start erp; sleep 14
echo "--- 증상(systemctl)"; systemctl show -p ActiveState -p SubState -p Result -p NRestarts erp | tr '\n' ' '; echo
echo "--- journal 에서 원인 줄"; journalctl -u erp --no-pager -o cat --since "-30sec" | grep -iE "already in use|Address already|Web server failed|APPLICATION FAILED|Port 18480" | head -3 | cut -c1-160
echo "--- 진단 1: 누가 쓰는가(ss)"; ss -ltnp 'sport = :18480'
echo "--- 진단 2: lsof"; lsof -nP -iTCP:18480 -sTCP:LISTEN | head -3
echo "--- 진단 3: fuser"; fuser -v 18480/tcp 2>&1 | head -3
echo "--- 복구: 점유 프로세스 종료 → reset-failed → 시작"
kill $SQ; sleep 1; systemctl reset-failed erp 2>/dev/null; t1=$(date +%s%N); systemctl start erp
until curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1; do sleep 0.3; done
echo "복구까지: $(( ($(date +%s%N) - t1) / 1000000 ))ms, 상태=$(systemctl is-active erp)"
