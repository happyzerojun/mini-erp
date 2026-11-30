#!/usr/bin/env bash
# 컨테이너 안에서 실행: systemd 재시작 정책, journald, logrotate, cron 확인
echo "## 1. 프로세스를 SIGKILL 로 죽인 뒤 다시 응답할 때까지(3회)"
for i in 1 2 3; do
  pid=$(systemctl show -p MainPID --value erp)
  t0=$(date +%s%N); kill -9 "$pid"
  until curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1; do sleep 0.2; done
  t1=$(date +%s%N)
  echo "run $i: old_pid=$pid new_pid=$(systemctl show -p MainPID --value erp) recovered_in=$(( (t1 - t0) / 1000000 ))ms NRestarts=$(systemctl show -p NRestarts --value erp)"
  sleep 20
done
echo "## 2. journalctl: 재시작 관련 줄(유닛 기준)"
journalctl -u erp --no-pager -o short-iso | grep -E "Main process exited|Failed with result|Scheduled restart|Started erp|Stopped erp" | tail -8
echo "## 3. 오류 이상만, 최근 10분"
journalctl -u erp -p err --since "-10min" --no-pager | tail -3
echo "## 4. 저널 용량"
journalctl --disk-usage
echo "## 5. 유닛 cgroup 제한 확인"
systemctl show erp -p MemoryMax -p CPUQuotaPerSecUSec -p LimitNOFILE -p Restart -p RestartUSec
cg=/sys/fs/cgroup$(cut -d: -f3 /proc/$(systemctl show -p MainPID --value erp)/cgroup); echo "cgroup=$cg"; echo "memory.max=$(cat $cg/memory.max) cpu.max=$(cat $cg/cpu.max)"
echo "## 6. SIGTERM(정상 종료)에서는 재시작하는가"
pid=$(systemctl show -p MainPID --value erp); kill -TERM "$pid"; sleep 8
journalctl -u erp --no-pager -o short-iso --since "-20sec" | grep -E "Main process exited|Scheduled restart|Deactivated|Started" | tail -4
echo "after SIGTERM: ActiveState=$(systemctl show -p ActiveState --value erp) Result=$(systemctl show -p Result --value erp) ExecMainStatus=$(systemctl show -p ExecMainStatus --value erp)"
systemctl restart erp; sleep 1
