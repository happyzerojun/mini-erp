#!/usr/bin/env bash
# 직접(HTTP 18480) 대 nginx(HTTPS 443): 새 연결과 연결 재사용의 지연. 40회, 단위 ms.
stat() { sort -n | awk '{a[NR]=$1} END {printf "median=%.2f p95=%.2f max=%.2f\n", a[int(NR*0.5)+1], a[int(NR*0.95)], a[NR]}'; }
fmt='%{time_connect} %{time_appconnect} %{time_starttransfer} %{time_total}\n'
echo "## 새 연결마다 요청(40회)"
for name in "direct_http http://127.0.0.1:18480/actuator/health" "nginx_https_h2 https://127.0.0.1/actuator/health"; do
  set -- $name
  for i in $(seq 1 40); do curl -sk -o /dev/null -w "$fmt" "$2"; done > /tmp/$1.txt
  echo "$1 connect: $(awk '{print $1*1000}' /tmp/$1.txt | stat)"
  echo "$1 tls_handshake_done(appconnect): $(awk '{print $2*1000}' /tmp/$1.txt | stat)"
  echo "$1 total: $(awk '{print $4*1000}' /tmp/$1.txt | stat)"
done
echo "## HTTP/1.1 로 nginx(TLS) 새 연결"
for i in $(seq 1 40); do curl -sk --http1.1 -o /dev/null -w "$fmt" https://127.0.0.1/actuator/health; done > /tmp/h1.txt
echo "nginx_https_h1 total: $(awk '{print $4*1000}' /tmp/h1.txt | stat)  tls: $(awk '{print ($2-$1)*1000}' /tmp/h1.txt | stat)"
echo "## 한 curl 에서 같은 연결을 재사용(40개 URL)"
urls=$(for i in $(seq 1 40); do printf 'https://127.0.0.1/actuator/health '; done)
curl -sk $urls -o /dev/null -w "$fmt" > /tmp/reuse.txt
echo "reuse total(첫 요청 제외 39개): $(tail -n +2 /tmp/reuse.txt | awk '{print $4*1000}' | stat)  first: $(head -1 /tmp/reuse.txt | awk '{print $4*1000}')"
echo "## TLS 정보"; echo | openssl s_client -connect 127.0.0.1:443 2>/dev/null | grep -E "Protocol|Cipher|Verification|subject=" | head -4
echo | openssl s_client -connect 127.0.0.1:443 -tls1_2 2>/dev/null | grep -E "Protocol|Cipher" | head -2
echo "## nginx 접근 로그의 rt(요청 시간)와 urt(업스트림 시간) 마지막 3줄"; tail -3 /var/log/nginx/erp_access.log | cut -c60-200
