#!/usr/bin/env bash
# 호스트에서 실행: ufw 적용 전후, 포트별 접근 결과(호스트 → 컨테이너 게시 포트).
cd "$(dirname "$0")/.."
C=erp-linuxops
probe() { # label url
  code=$(curl -sk -m 4 -o /dev/null -w "%{http_code}" "$2" 2>/dev/null); [ "$code" = "000" ] && code="접근 실패(시간 초과/거절)"; echo "  $1: $code"
}
probe_ssh() { b=$(nc -w 3 127.0.0.1 18022 </dev/null 2>/dev/null | head -1); echo "  ssh(18022): ${b:-접근 실패(배너 없음)}"; }
state() {
  probe "앱 직접 http://:18480/actuator/health (앱은 0.0.0.0 바인드)" http://127.0.0.1:18480/actuator/health
  probe "nginx https://:18443/actuator/health" https://127.0.0.1:18443/actuator/health
  probe_ssh
}
echo "## 적용 전"; docker exec $C bash -c 'ufw status | head -1; iptables -S | head -4'; state
docker exec $C bash -c 'ufw --force reset >/dev/null; ufw default deny incoming >/dev/null; ufw default allow outgoing >/dev/null; ufw allow 22/tcp >/dev/null; ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null; ufw logging low >/dev/null; ufw --force enable'
echo "## 적용 후 (허용: 22, 80, 443)"; docker exec $C ufw status verbose | sed -n 1,12p; state
echo "## 차단된 시도의 흔적(커널 로그 [UFW BLOCK], 목적지 포트 18480)"
docker exec $C bash -c 'echo "차단 로그 규칙의 패킷 수(ufw-after-logging-input, 허용 목록 밖의 입력):"; iptables -L ufw-after-logging-input -n -v | head -3'
echo "## 내부 접근은 영향 없음(컨테이너 안에서 127.0.0.1:18480)"
docker exec $C curl -s -m 3 -o /dev/null -w "  localhost 앱 직접: %{http_code}\n" http://127.0.0.1:18480/actuator/health
