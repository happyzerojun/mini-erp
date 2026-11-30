#!/usr/bin/env bash
# 디스크 풀 장애: 20MB tmpfs 를 /var/log/erp 에 마운트해 두고 (1) 지운 파일이 공간을 쥐고 있는 경우 (2) 완전히 가득 찬 경우를 만든다.
echo "## 준비: /var/log/erp 에 20MB tmpfs"
systemctl stop erp; mount -t tmpfs -o size=20m,uid=999,gid=999 tmpfs /var/log/erp 2>&1; systemctl start erp
until curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1; do sleep 0.5; done
df -h /var/log/erp | tail -1
echo "## 1. 삭제했는데 공간이 안 돌아오는 경우(지운 파일을 프로세스가 계속 열고 있음)"
( exec 3>/var/log/erp/big.log; dd if=/dev/zero bs=1M count=15 >&3 2>/dev/null; sleep 600 ) & HOG=$!
sleep 2
echo "삭제 전: $(df -h /var/log/erp | tail -1 | awk '{print "used="$3" avail="$4" use%="$5}')  파일: $(ls -la /var/log/erp | grep big | awk '{print $5}') bytes"
rm /var/log/erp/big.log
echo "rm 후:   $(df -h /var/log/erp | tail -1 | awk '{print "used="$3" avail="$4" use%="$5}')  du=$(du -sh /var/log/erp | cut -f1) (df 와 du 가 어긋난다)"
echo "진단(lsof +L1: 링크 수 0 인데 열린 파일):"; lsof +L1 /var/log/erp 2>/dev/null | head -3 | cut -c1-120
echo "복구: 쥐고 있는 프로세스를 종료"; kill $HOG 2>/dev/null; sleep 1
echo "종료 후: $(df -h /var/log/erp | tail -1 | awk '{print "used="$3" avail="$4" use%="$5}')"
echo "## 2. 디스크가 가득 찬 경우"
dd if=/dev/zero of=/var/log/erp/filler bs=1M 2>&1 | tail -1
echo "상태: $(df -h /var/log/erp | tail -1 | awk '{print "used="$3" avail="$4" use%="$5}')"
echo "--- 앱 로그를 많이 만드는 요청(잘못된 로그인 300회) 중 상태"
for i in $(seq 1 300); do curl -s -m 2 -o /dev/null -X POST -H 'Content-Type: application/json' -d '{"username":"x","password":"y"}' http://127.0.0.1:18480/auth/login; done
echo "헬스: $(curl -s -m 3 http://127.0.0.1:18480/actuator/health)   app.log 크기: $(stat -c %s /var/log/erp/app.log) bytes"
echo "journal 의 디스크 관련 오류:"; journalctl -u erp --no-pager -o cat --since "-2min" | grep -iE "No space|ENOSPC|disk" | sort | uniq -c | head -3 | cut -c1-160
echo "--- 가득 찬 상태에서 서비스 재시작"
t0=$(date +%s%N); systemctl restart erp --no-block; ok=no
for i in $(seq 1 60); do curl -fsS -m 1 http://127.0.0.1:18480/actuator/health >/dev/null 2>&1 && { ok=yes; break; }; sleep 0.5; done
echo "재시작 후 응답: $ok ($(( ($(date +%s%N) - t0) / 1000000 ))ms) 상태=$(systemctl is-active erp)"
echo "--- 진단 명령"
echo "df -h:"; df -h /var/log/erp | tail -1
echo "du(상위):"; du -ah /var/log/erp 2>/dev/null | sort -rh | head -3
echo "df -i: $(df -i /var/log/erp | tail -1 | awk '{print "inodes used="$3" use%="$5}')"
echo "--- 복구: 큰 파일 삭제 + 로그 회전"
rm -f /var/log/erp/filler; logrotate -f /etc/logrotate.d/erp 2>&1 | grep -E "error" | head -2
echo "복구 후: $(df -h /var/log/erp | tail -1 | awk '{print "used="$3" avail="$4" use%="$5}')  헬스: $(curl -s -m 3 http://127.0.0.1:18480/actuator/health | cut -c1-20)"
systemctl stop erp; umount /var/log/erp; systemctl start erp
