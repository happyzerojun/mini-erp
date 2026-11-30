#!/usr/bin/env bash
echo "## logrotate: 강제 회전 전"; ls -la /var/log/erp/
logrotate -vf /etc/logrotate.d/erp 2>&1 | grep -E "rotating|copying|truncating|compressing|error" | head -6
echo "## 회전 후"; ls -la /var/log/erp/
echo "## cron: 헬스 체크 기록(최근 3줄)"; tail -3 /var/log/erp-health.log
echo "## cron 실행 로그"; journalctl -u cron --no-pager -o short-iso | grep -E "CMD|erp-health" | tail -3
