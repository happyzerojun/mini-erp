#!/usr/bin/env bash
# tc netem 으로 lo 에 지연·손실을 주입하고 앱 응답 시간 변화를 잰다. lo 의 모든 패킷(클라이언트↔nginx, nginx↔앱)에 걸린다.
trap 'tc qdisc del dev lo root 2>/dev/null' EXIT
N=40
stat() { sort -n | awk '{a[NR]=$1} END {if (NR==0) {print "n=0"; exit} m=int(NR*0.5)+1; q=int(NR*0.95); if (q<1) q=1; printf "n=%d median=%.0f p95=%.0f max=%.0f", NR, a[m], a[q], a[NR]}'; }
run() { # label netem-args
  label="$1"
  tc qdisc del dev lo root 2>/dev/null; [ -n "$2" ] && tc qdisc add dev lo root netem $2
  r0=$(nstat -az TcpRetransSegs 2>/dev/null | awk '/TcpRetransSegs/ {print $2}')
  for kind in http https; do
    url=http://127.0.0.1:18480/actuator/health; [ $kind = https ] && url=https://127.0.0.1/actuator/health
    ok=0; : > /tmp/n_$kind.txt
    for i in $(seq 1 $N); do
      out=$(curl -sk -m 20 -o /dev/null -w "%{http_code} %{time_total}" $url)
      [ "${out%% *}" = 200 ] && echo "$(echo "${out##* } * 1000" | bc -l)" >> /tmp/n_$kind.txt
    done
    echo "$label | $kind | $(stat < /tmp/n_$kind.txt) ms | failed=$((N - $(wc -l < /tmp/n_$kind.txt)))"
  done
  r1=$(nstat -az TcpRetransSegs 2>/dev/null | awk '/TcpRetransSegs/ {print $2}')
  echo "$label | TCP 재전송 세그먼트 증가: $((r1 - r0))"
}
echo "## 지연 주입(한 방향 지연, 왕복은 약 2배)"
run "none" ""
for d in 10 25 50 100; do run "delay ${d}ms" "delay ${d}ms"; done
echo "## 손실 주입(지연 없음)"
for l in 1 5 10; do run "loss ${l}%" "loss ${l}%"; done
