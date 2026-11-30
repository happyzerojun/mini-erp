#!/usr/bin/env bash
# lo 에서 tcpdump 로 3-way handshake, 종료(FIN), TIME_WAIT, keepalive 프로브를 관찰한다.
PORT=18480
echo "## 1. 요청 한 건의 TCP 흐름(HTTP/1.1, 연결 닫음)"
tcpdump -i lo -nn -tt -l "tcp port $PORT" -w /tmp/one.pcap >/dev/null 2>&1 & TP=$!
sleep 1
curl -s -H "Connection: close" -o /dev/null http://127.0.0.1:$PORT/actuator/health
sleep 1; kill $TP; wait $TP 2>/dev/null
tcpdump -r /tmp/one.pcap -nn -ttt -S 2>/dev/null | sed -E 's/IP 127.0.0.1\.//g; s/ > 127.0.0.1\./ > /' | cut -c1-120 | head -14
echo
echo "## 2. 짧은 연결 2,000개 직후의 소켓 상태"
before=$(ss -tan state time-wait | tail -n +2 | wc -l)
for i in $(seq 1 2000); do curl -s -H "Connection: close" -o /dev/null http://127.0.0.1:$PORT/actuator/health; done
echo "time_wait before=$before after_2000_requests=$(ss -tan state time-wait | tail -n +2 | wc -l)"
echo "which side: sport=$PORT (서버가 먼저 닫음): $(ss -tan state time-wait "( sport = :$PORT )" | tail -n +2 | wc -l)  dport=$PORT: $(ss -tan state time-wait "( dport = :$PORT )" | tail -n +2 | wc -l)"
ss -tano state time-wait "( sport = :$PORT )" | sed -n 2,3p
echo "tcp_tw_reuse=$(sysctl -n net.ipv4.tcp_tw_reuse) ip_local_port_range=$(sysctl -n net.ipv4.ip_local_port_range)"
for t in 30 32; do sleep $t; echo "t+~${t}s later: time_wait=$(ss -tan state time-wait | tail -n +2 | wc -l)"; done
sleep 5; echo "t+~99s: time_wait=$(ss -tan state time-wait | tail -n +2 | wc -l)"
echo
echo "## 3. TCP keepalive 프로브(유휴 5초 뒤 3초 간격, 연결은 요청 없이 14초 유지)"
tcpdump -i lo -nn -tt -l "tcp port $PORT" -w /tmp/ka.pcap >/dev/null 2>&1 & TP=$!
sleep 1
( sleep 14 ) | socat - TCP:127.0.0.1:$PORT,so-keepalive=1,keepidle=5,keepintvl=3,keepcnt=3 >/dev/null 2>&1
sleep 1; kill $TP; wait $TP 2>/dev/null
tcpdump -r /tmp/ka.pcap -nn -ttt 2>/dev/null | sed -E 's/IP 127.0.0.1\.//g; s/ > 127.0.0.1\./ > /' | cut -c1-110 | head -22
