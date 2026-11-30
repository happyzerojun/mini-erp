# Linux 서버 운영과 네트워크 실습

가상 데이터로 만든 학습용 미니 ERP 를 **Ubuntu 24.04 컨테이너(systemd 가 PID 1)** 에 올려 운영 작업을 직접 해 보고 측정한 기록이다. 서비스 운영(systemd, journald, logrotate, cron), 네트워크(nginx 리버스 프록시 + TLS, ufw/iptables, ss, tcpdump, tc), 장애 대응(디스크 풀, OOM, 포트 점유, FD 소진)과 런북, SSH 하드닝(키 인증, root 차단, fail2ban)을 다룬다. 숫자는 `linuxops/results/` 의 파일에서 가져왔고, 원인을 확인하지 못한 것은 "원인 미확인"으로 적었다.

> **한계(먼저 읽을 것)**: 실제 베어메탈이나 클라우드 VM 이 아니라 **맥의 Docker Desktop 안에서 도는 privileged 컨테이너**다. 커널은 Docker Desktop 의 리눅스 VM 커널(`7.0.14-linuxkit`)이고 네트워크는 루프백과 Docker 브리지뿐이다(실제 NIC, 스위치, 인터넷 구간 없음). 디스크는 tmpfs 라서 ext4/XFS 의 입출력 특성과 inode 동작은 다르다. systemd 를 컨테이너 안에서 돌리는 것은 시험용 구성이며 운영 방식이 아니다. 아래의 "운영 경험"은 이 환경에서 명령과 절차를 익히고 측정한 것이지 실제 서버 운영 경력이 아니다.

환경: 맥(Apple Silicon 8코어, 메모리 16GB), Docker 29.8.2, Ubuntu 24.04.5(systemd 255), OpenJDK 21.0.13, nginx 1.24.0, OpenSSH 9.6p1, fail2ban 1.0.2, ufw 0.36.2, tcpdump 4.99.4, OpenSSL 3.0.13, cgroup v2. 앱은 `feat/security` 브랜치의 Spring Boot 3.5.16 JAR(H2 기본 프로파일)이다. 이 브랜치는 `feat/security` 에서 분기했다.

## 1주차: 요구사항 · 구성도

### 요구사항

| 코드 | 요구 | 확인 방법 |
|---|---|---|
| L1 | 앱을 systemd 유닛으로 등록: 실패 시 재시작, 메모리·CPU 제한, 로그는 journald | `systemctl`, `journalctl`, cgroup 파일 |
| L2 | 로그 회전(logrotate), 정기 작업(cron) | 강제 회전, cron 실행 기록 |
| L3 | nginx 리버스 프록시 + TLS(자체서명), HTTP→HTTPS 리다이렉트 | curl, openssl s_client |
| L4 | 방화벽: 앱 포트는 외부에서 막고 22/80/443 만 연다 | 호스트에서 접근 시도 전후 |
| L5 | TCP 관찰: 3-way handshake, 종료, TIME_WAIT, keepalive | tcpdump, ss |
| L6 | 지연·손실 주입 후 응답 시간 변화 | tc netem, curl |
| L7 | 장애 4종(디스크 풀, OOM, 포트 점유, FD 소진)을 일으키고 진단·복구 런북 | 런북 5개 |
| L8 | SSH 키 인증, root 로그인 차단, fail2ban | 적용 전후 비교 |

### 구성도

```
호스트(맥) ──포트 게시(127.0.0.1)──▶ 컨테이너 erp-linuxops (privileged, systemd)
 18443 ─▶ 443  nginx(TLS 1.2/1.3, HTTP/2) ─ proxy_pass(keepalive 32) ─▶ 127.0.0.1:18480 Spring Boot (systemd: erp.service)
 18022 ─▶ 22   sshd (키 인증만, fail2ban)                                  User=erp, MemoryMax=700M, CPUQuota=200%
 18480 ─▶ 18480 앱 직접 포트(0.0.0.0 바인드: ufw 가 외부 접근을 막는다)       LimitNOFILE=65536, Restart=on-failure
 컨테이너 안: ufw(22/80/443 허용), cron(1분 헬스체크), logrotate, journald, fail2ban(nftables)
```

설정 파일은 `linuxops/conf/`, 컨테이너 이미지는 `linuxops/Dockerfile`, 기동·설정은 `linuxops/scripts/provision.sh`, 측정 스크립트는 `linuxops/scripts/`. 비밀값(JWT 키, 관리자·ops·root 비밀번호)은 컨테이너 안에서 무작위로 만들고 커밋하지 않는다.

### 대안 비교

| 결정 | 고른 것 | 안 고른 것과 이유 |
|---|---|---|
| 실습 환경 | privileged 컨테이너 + systemd | VM(Multipass, UTM): 더 실제에 가깝지만 이번에는 설치하지 않았다. 일반 컨테이너(PID 1 이 앱)는 systemd·cgroup 제한·fail2ban 을 시험할 수 없다. |
| 프로세스 관리 | systemd 유닛 | supervisord: 의존성·cgroup 제한·journald 연동이 없다. 컨테이너 오케스트레이터는 이번 범위 밖이다. |
| 로그 | stdout → journald + 파일(logrotate) | 파일만: `journalctl` 의 유닛별 조회와 우선순위 필터를 못 쓴다. journald 만: 파일 로그를 읽는 도구가 있으면 불편하다. 둘 다 남겼다. |
| 리버스 프록시 | nginx | HAProxy/Traefik: 시도하지 않았다. nginx 는 정적 설정이 단순하고 로그에 `request_time`·`upstream_response_time` 을 남기기 쉽다. |
| 방화벽 | ufw(iptables 백엔드) | nftables 직접 작성: 규칙을 더 세밀하게 쓸 수 있지만 이번 요구(포트 허용/차단)에는 ufw 로 충분했다. |
| 브루트포스 방어 | fail2ban | 포트 노킹, SSH 포트 변경: 보조 수단일 뿐이라 이번에는 하지 않았다. |

## 2주차: 구현과 측정

### 서비스 운영: systemd 유닛(`conf/erp.service`)

`User=erp`, `Restart=on-failure`(3초 뒤), `MemoryMax=700M`, `CPUQuota=200%`, `LimitNOFILE=65536`, `NoNewPrivileges`, `ProtectSystem=full`, `PrivateTmp`. cgroup 에 실제로 반영된 값은 `memory.max=734003200`, `cpu.max=200000 100000` 으로 확인했다.

| 실측 | 결과 |
|---|---|
| SIGKILL 후 서비스가 다시 응답할 때까지(3회) | 7,970 / 7,739 / 7,823 ms (RestartSec 3초 + JVM 기동, 앱 로그의 기동 시간 3.9초) |
| journal 로 본 재시작 | `Main process exited, code=killed, status=9/KILL` → `Failed with result 'signal'` → `Scheduled restart job, restart counter is at N` → `Started` |
| 저널 용량 | 8.0MB |

**유닛 결함 두 건을 시험에서 발견해 고쳤다.**

1. `kill -TERM`(정상 종료 요청)을 보내면 JVM 이 종료 코드 143 으로 끝나 systemd 가 실패로 보고 `on-failure` 재시작을 했다(`status=143`, `Failed with result 'exit-code'`). `SuccessExitStatus=143` 을 추가하자 `Deactivated successfully` 로 재시작 없이 끝났다(`results/systemd_sigterm.txt`).
2. `StartLimitIntervalSec`/`StartLimitBurst` 를 `[Service]` 에 두었더니 `Unknown key name ... in section 'Service', ignoring` 로 무시되어, 죽는 서비스가 62초에 26번 재시작됐다. `[Unit]` 으로 옮긴 뒤에는 5번 뒤 `failed` 로 멈췄다.

### logrotate, cron

- 강제 회전(`logrotate -f`): `app.log` 67,365바이트가 `app.log.1` 로 복사되고 원본은 0바이트로 잘렸다(JVM 이 파일을 계속 열고 있어 `copytruncate`).
- cron: 1분마다 헬스 체크가 `/var/log/erp-health.log` 에 `ok` 를 남겼다.
- **둘 다 처음에는 동작하지 않았다.** `docker cp` 가 파일을 호스트 uid 로 만들어서, logrotate 는 `Ignoring ... because the file owner is wrong`, cron 은 `WRONG FILE OWNER` 로 설정을 무시했다. `chown root:root` 후 동작했다. 설정 파일 소유자와 권한은 이런 데몬들이 직접 검사한다.

### nginx 리버스 프록시 + TLS

자체서명 인증서(30일), TLS 1.2/1.3, HTTP/2, 80 → 443 리다이렉트(301), 업스트림 keepalive 32. 접근 로그에 `rt`(요청 시간)와 `urt`(업스트림 시간)를 남긴다.

nginx 1.24(Ubuntu 24.04)에는 `http2 on;` 지시어가 없어(1.25.1 부터) 첫 설정이 `unknown directive "http2"` 로 실패했다. `listen 443 ssl http2;` 로 고쳤다.

curl 로 본 지연(루프백, 40회, ms, `results/tls_latency.txt`):

| 경로 | 연결 | TLS 핸드셰이크 완료 | 전체 |
|---|---|---|---|
| 앱 직접 HTTP(새 연결) | 0.05 | - | 중앙값 1.75, p95 5.72 |
| nginx HTTPS(HTTP/2, 새 연결) | 0.05 | 2.02 | 중앙값 3.59, p95 5.99 |
| nginx HTTPS(HTTP/1.1, 새 연결) | | TLS 약 1.93 | 중앙값 3.27 |
| nginx HTTPS(한 연결 재사용, 39개) | | | 중앙값 1.08, p95 1.36 (첫 요청 4.33) |

루프백이라 왕복 지연이 거의 없어서 TLS 의 비용은 CPU(핸드셰이크 약 2ms)로만 보인다. 연결을 재사용하면 새 연결 대비 약 3분의 1이다. 협상된 프로토콜은 TLSv1.3(`TLS_AES_256_GCM_SHA384`)이고 TLS 1.2 도 ECDHE-RSA-AES256-GCM-SHA384 로 동작한다. 자체서명이라 검증 오류(`self-signed certificate`)가 나온다.

### 방화벽(ufw)

앱은 일부러 `0.0.0.0:18480` 에 바인드해 두었다(운영에서는 127.0.0.1 이 맞다). 호스트에서 게시된 포트로 접근:

| 접근 | 적용 전 | 적용 후(deny incoming, 22/80/443 허용) |
|---|---|---|
| 앱 직접 `:18480/actuator/health` | 200 | 접근 실패(시간 초과) |
| nginx `:18443` | 200 | 200 |
| ssh `:18022` | 배너 응답 | 배너 응답 |
| 컨테이너 안에서 `127.0.0.1:18480` | 200 | 200(루프백은 영향 없음) |

`iptables -L INPUT` 에 `policy DROP 8 packets, 480 bytes` 처럼 차단 패킷 수가 카운트되고 `[UFW BLOCK]` 로그 규칙의 패킷 수도 올라갔다(`results/firewall.txt`). 커널 로그(`dmesg`)에 `[UFW BLOCK]` 줄이 나오는 것은 확인하지 못했다(원인 미확인, 로그 규칙은 분당 3건으로 제한된다).

### TCP 관찰(tcpdump, ss; `results/tcp_observe.txt`)

- **3-way handshake**(루프백, 앱 직접): SYN → SYN/ACK 29µs 뒤 → ACK 18µs 뒤. 요청(PSH)은 ACK 94µs 뒤에 나가고, 응답은 약 10.3ms 뒤(앱 처리 시간)에 온다. 종료는 `Connection: close` 에서 클라이언트 FIN → 서버 FIN/ACK → ACK 4패킷.
- **TIME_WAIT**: 짧은 연결 2,000개 직후 TIME_WAIT 소켓이 2,653개(클라이언트·서버 양쪽에 생겨 `sport=18480` 1,335개, `dport=18480` 1,318개). `ss -o` 의 타이머가 `timewait,57sec` 로 시작해 약 62초 뒤 1개로 줄었다(리눅스 TIME_WAIT 고정 60초와 일치). `tcp_tw_reuse=2`(루프백에만 재사용), `ip_local_port_range=32768 60999`.
- **keepalive**: `SO_KEEPALIVE`(유휴 5초, 간격 3초, 횟수 3)인 연결에서 첫 프로브가 5.14초, 두 번째가 그 5.06초 뒤에 나갔고 상대가 즉시 ACK 했다. 프로브에 응답이 오면 타이머가 처음(keepidle 5초)부터 다시 시작해서, 간격(3초)은 응답이 없을 때만 쓰인다. 응답이 없을 때 끊기는 시간(keepidle + keepintvl × keepcnt)은 이번 시험에서 재지 않았다.

### 지연·손실 주입(tc netem on `lo`; `results/netem.txt`)

`lo` 에 걸었으므로 클라이언트 ↔ nginx 와 nginx ↔ 앱 구간 모두 영향을 받는다. 한 방향 지연 d, 요청 40회, 새 연결, 단위 ms(중앙값 / p95).

| 한 방향 지연 d | HTTP 직접 | HTTP / d | HTTPS(nginx 경유) | HTTPS / d |
|---|---|---|---|---|
| 없음 | 1 / 2 | | 2 / 3 | |
| 10ms | 47 / 54 | 4.7 | 103 / 108 | 10.3 |
| 25ms | 115 / 125 | 4.6 | 239 / 252 | 9.6 |
| 50ms | 215 / 226 | 4.3 | 437 / 449 | 8.7 |
| 100ms | 416 / 425 | 4.2 | 846 / 1,043 | 8.5 |

해석: HTTP 새 연결은 왕복 2번(핸드셰이크 1 + 요청 1) = 4d 로 예상했고 실측 4.2~4.7d 였다. HTTPS 는 TCP 1 + TLS 1.3 1 + 요청 1 + nginx → 앱 요청 1 = 왕복 4번 = 8d 로 예상했고 실측 8.5~10.3d 였다(지연이 작을수록 비율이 큰 것은 고정 처리 시간 때문으로 보이나 분해하지 않았다).

손실(지연 없음):

| 손실 | HTTP 중앙값 / p95 / 최대 | HTTPS 중앙값 / p95 / 최대 | TCP 재전송 세그먼트 증가 | 실패 |
|---|---|---|---|---|
| 1% | 0 / 2 / 1,053 | 3 / 6 / 1,058 | 15 | 0 |
| 5% | 1 / 1,032 / 1,061 | 7 / 1,052 / 2,079 | 93 | 0 |
| 10% | 210 / 1,264 / 2,038 | 214 / 1,238 / 1,498 | 156 | 0 |

손실이 낮아도 가끔 1초 이상 걸리는 요청이 생겼다(최대 약 1,050ms = 초기 재전송 타임아웃 약 1초와 일치하지만 SYN 손실 때문인지는 패킷 단위로 확인하지 않았다). 중앙값은 손실 5%까지 거의 변하지 않고 꼬리(p95)만 커졌다. 20초 타임아웃 안에서 실패한 요청은 없었다.

### 자원 제한: CPUQuota(`results/cpuquota.txt`)

헬스 엔드포인트에 1,500 req/s 를 25초(nginx TLS 경유, 호스트 k6 에서 Docker 포트 게시 경유). 워밍업 뒤 측정했고 200%는 처음과 마지막에 두 번 쟀다.

| CPUQuota | p50 / p95 / p99 | 놓친 반복 | 앱 CPU 사용(25초 중) | 제한으로 멈춘 구간 |
|---|---|---|---|---|
| 200%(1회) | 0.5 / 0.6 / 1.7ms | 0 | 5.5초 | 0 |
| 50% | 0.5 / 0.6 / 1.1ms | 0 | 5.5초 | 0 |
| 100% | 0.5 / 0.6 / 1.2ms | 0 | 5.4초 | 0 |
| **25%** | 0.5 / **81.0** / **104.7**ms | 32 | 5.5초 | **59회, 14.7초** |
| 200%(2회) | 0.5 / 0.6 / 1.7ms | 0 | 5.4초 | 0 |

이 부하는 앱 CPU 를 25초에 약 5.5초(코어 22%)만 써서, 쿼터가 그 수준(25%)으로 낮아졌을 때 처음 스로틀링이 걸렸다. 쿼터를 넘지 않으면 영향이 없고, 쿼터에 걸리면 처리량보다 지연 꼬리가 먼저 커졌다. 워밍업 없이 처음 잰 한 번(콜드 JVM)은 200% 에서도 스로틀링이 80회, p95 864ms 였다(결과 파일은 이후 시험에서 덮어써서 남아 있지 않고, 출력만 확인했다. JIT 컴파일 때문이라고 보나 확인하지 않았다).

### SSH 하드닝, fail2ban(`runbooks/05-ssh-hardening.md`, `results/ssh_hardening.txt`)

| 확인 | 전 | 후 |
|---|---|---|
| 제안되는 인증 방식 | `publickey,password` | `publickey` |
| ops 비밀번호 로그인 | 성공 | 거절 |
| root 비밀번호 / 키 로그인 | 성공 / 성공 | 거절 / 거절 |
| ops 키 로그인 | 성공 | 성공 |
| MaxAuthTries | 6 | 3 |

fail2ban(3회 실패 시 차단, 120초): 잘못된 사용자로 접속하면 첫 시도에서 차단까지 1초, 약 6초(두 번)였고 nftables 집합에 IP 가 들어가 올바른 키로도 접속이 거절(exit 255)됐으며 해제 후 정상이었다. 차단된 IP 는 Docker 게이트웨이(172.28.0.1)였다.

### 막힌 점과 해결

- 컨테이너에서 `ports.ubuntu.com` 으로 apt 가 안 됐다(원인 미확인). 국내 미러로 바꿨다.
- 위의 유닛 결함 둘, nginx `http2` 지시어, 설정 파일 소유자(logrotate·cron).
- 처음 측정 스크립트들의 셸/awk 문법 오류로 재실행한 것이 몇 번 있다.

### 얻은 점

- 설정을 쓰는 것과 동작을 확인하는 것은 다르다. 이번에 "썼는데 안 되던" 것이 다섯 개(유닛 SIGTERM, StartLimit 위치, nginx http2, cron·logrotate 소유자)였다.
- 데몬은 설정 파일의 소유자와 권한까지 검사한다.

### 면접 꼬리질문

1. `Restart=on-failure` 인데 `kill -TERM` 에 재시작이 걸린 이유는? → JVM 이 종료 코드 143 으로 끝나는데 systemd 는 0 이 아닌 코드를 실패로 본다. `SuccessExitStatus=143` 으로 해결했다.
2. 서비스가 죽었다 살아나는 데 걸린 시간은? → SIGKILL 후 7.7~8.0초(RestartSec 3초 + JVM 기동).
3. TLS 를 붙이면 지연이 얼마나 늘었나? → 루프백에서 새 연결 기준 1.75ms → 3.59ms(핸드셰이크 약 2ms). 연결을 재사용하면 1.08ms. 왕복 지연이 큰 환경에서는 TLS 1.3 핸드셰이크가 왕복 1번을 더 쓴다(tc 로 d 가 100ms 일 때 HTTP 416ms, HTTPS 846ms).
4. TIME_WAIT 는 왜 60초인가? → 늦게 도착한 패킷이 새 연결에 섞이지 않게 하는 대기다. 짧은 연결을 많이 만들면 쌓이고(2,000개 → 2,653 소켓), 한 클라이언트 IP 가 한 목적지로 보낼 수 있는 새 연결 수는 임시 포트 범위(28,232개)를 60초로 나눈 값(이론상 약 470개/초)으로 제한된다. 이 한계 자체를 재지는 않았다.
5. 방화벽 규칙은 어떻게 확인했나? → 호스트에서 앱 포트(18480)와 nginx 포트(18443)에 접근해 전후를 비교하고, `iptables` 의 DROP 정책 패킷 수를 봤다.

### 세미나용 1분 설명

"미니 ERP 를 Ubuntu 컨테이너에 systemd 유닛으로 올리고, 앞에 nginx 와 TLS 를 붙이고, ufw 로 앱 포트를 막았습니다. 프로세스를 SIGKILL 하면 약 8초 만에 되살아납니다. tc 로 지연을 주입했더니 새 연결 HTTP 는 왕복 2번이라 지연의 4배, HTTPS 는 왕복 4번이라 약 8~10배가 걸렸습니다. 설정은 썼는데 안 되던 것이 다섯 개 있었고, 하나씩 로그로 찾았습니다."

### 회상 질문 5개

<details><summary>1. (개념) cgroup v2 의 `memory.max` 와 `MemoryMax` 의 관계는?</summary>

systemd 의 `MemoryMax` 가 서비스 cgroup 의 `memory.max` 로 반영된다. 이번에 734003200(=700M)으로 확인했다.
</details>

<details><summary>2. (왜) SuccessExitStatus=143 이 필요한 이유는?</summary>

JVM 은 SIGTERM 을 받으면 종료 코드 143 으로 끝난다. 0 이 아니라서 systemd 가 실패로 보고 Restart=on-failure 가 재시작한다.
</details>

<details><summary>3. (트레이드오프) TLS 종료를 nginx 에서 하는 이유와 대가는?</summary>

앱은 평문 HTTP 만 처리하고 인증서 관리를 한곳에 모은다. 대신 nginx ↔ 앱 구간은 평문이라 같은 호스트 안에서만 쓰는 구성이어야 한다.
</details>

<details><summary>4. (장애 상황) logrotate 가 아무 일도 안 한다면 무엇을 보나?</summary>

`logrotate -d` 의 오류 메시지(설정 파일 소유자, 로그 디렉터리 권한)와 상태 파일. 이번에는 설정 파일 소유자가 root 가 아니었다.
</details>

<details><summary>5. (내 프로젝트) tc 로 지연을 주입했을 때 HTTP 와 HTTPS 의 배수가 다른 이유는?</summary>

HTTP 새 연결은 TCP 핸드셰이크 1 + 요청 1 = 왕복 2번, HTTPS 는 TCP 1 + TLS 1 + 요청 1 + 업스트림 요청 1 = 왕복 4번이다.
</details>

## 3주차: 장애 대응과 망가뜨리기 2개

런북은 `linuxops/runbooks/` 에 있다(포트 점유, OOM, FD 소진, 디스크 풀, SSH 하드닝). 이 절은 일으킨 장애와 결과 요약이다. 망가뜨리기 1은 OOM, 2는 FD 소진이다.

### 망가뜨리기 1: OOM kill(`runbooks/02-oom-kill.md`)

`MemoryMax=300M`(JVM 힙 512M 사전 할당보다 작음).

| 설정 | 결과 |
|---|---|
| 스왑 제한 없음 | **죽지 않았다.** `memory.events` 의 `max` 3,175번, 스왑 약 443MB 사용, 응답은 3~7ms. 조용히 스왑에 의존한다 |
| `MemorySwapMax=0` 추가 | 기동 직후 반복해서 OOM kill, 재시작 5회 뒤 `failed (Result=oom-kill)`. `dmesg`: `Memory cgroup out of memory: Killed process ... (java)`, `constraint=CONSTRAINT_MEMCG` |
| 복구(설정 제거, `reset-failed`, 시작) | 4.7초 |

### 망가뜨리기 2: 파일 디스크립터 소진(`runbooks/03-fd-exhaustion.md`)

LimitNOFILE=200, 유휴 시 fd 13. 유휴 연결 50/100/150개에서는 새 요청이 200, **250개에서 앱 fd 가 한도(200)에 닿고 새 요청이 실패**했다(journal: `Socket accept failed`). 연결 하나가 fd 하나(앱 fd ≈ 연결 수 + 13). LimitNOFILE=65536 으로 복구(6.8초) 후 250개·1,000개 모두 정상. 진단은 `/proc/<PID>/limits` 와 `ls /proc/<PID>/fd | wc -l`.

### 포트 점유(`runbooks/01-port-in-use.md`)

다른 프로세스가 18480 을 잡은 상태에서 시작하면 `Port 18480 was already in use` 로 실패해 `activating (auto-restart)` 를 반복. `ss -ltnp`, `lsof -i`, `fuser -v` 로 점유자(pid 10766 nc)를 확인하고 종료한 뒤 `reset-failed` + 시작으로 4.5초에 복구.

### 디스크 풀(`runbooks/04-disk-full.md`)

20MB tmpfs 에 15MB 파일을 프로세스가 열어 둔 채 `rm` 하면 `df` 는 그대로(used 16M, 76%)인데 `du` 는 8.0K 였다. `lsof +L1` 이 `(deleted)` 파일과 PID 를 보여 줬고, 그 프로세스를 끝내자 1%로 돌아왔다. 디스크가 가득 찼을 때(100%) 이 앱은 응답을 유지했고 재시작도 성공(4.7초)했지만 `app.log` 가 더 이상 늘지 않았고 journal 에 오류도 없었다(원인 미확인). `logrotate` 는 tmpfs 의 디렉터리 권한(1777) 때문에 거절해서 `su erp erp` 를 추가했다.

### 막힌 점과 해결

- OOM 시험이 처음에는 죽지 않았다. 스왑이 있어서였고, `MemorySwapMax=0` 으로 비로소 재현됐다.
- `systemd` 의 `StartLimit*` 위치 오류가 OOM 시험에서 드러났다(26번 재시작).

### 얻은 점

- 장애는 "죽었다/살았다"가 아니라 "조용히 열화"로 시작할 수 있다. 메모리 상한이 스왑으로 버티는 것, 디스크가 가득 찬 상태에서도 앱이 응답하며 파일 로그만 멈추는 것은 지표를 보지 않으면 모른다.
- 진단 명령은 한 번 일으켜 보고 출력을 본 것만 기억에 남는다.

### 면접 꼬리질문

1. OOM 으로 죽었는지 어떻게 확인하나? → `journalctl -u` 의 `killed by the OOM killer`/`Failed with result 'oom-kill'`, `dmesg` 의 `Memory cgroup out of memory: Killed process`, cgroup `memory.events` 의 `oom_kill`.
2. MemoryMax 를 줬는데 안 죽는 이유는? → 스왑이 있으면 상한 초과분이 스왑으로 나간다. 죽이려면 `MemorySwapMax=0`.
3. `df` 는 가득 찼는데 `du` 로 안 보이는 이유는? → 삭제된 파일을 프로세스가 열고 있다. `lsof +L1` 로 찾는다.
4. "Too many open files" 는 어떻게 진단하나? → `/proc/<PID>/limits` 로 서비스의 실제 한도를 보고, `ls /proc/<PID>/fd | wc -l` 로 사용 수를 본다. `ulimit -n` 은 현재 셸 값이라 서비스와 다르다.
5. SSH 를 어떻게 하드닝했고 어떻게 확인했나? → 키 인증만, root 차단, MaxAuthTries 3, AllowUsers, fail2ban. 하드닝 전후로 비밀번호·root·키 로그인 6가지를 직접 시도해 비교했다.

### 세미나용 1분 설명

"장애를 일부러 네 가지 일으켰습니다. 메모리 상한을 JVM 힙보다 작게 줬는데 처음에는 죽지 않고 스왑으로 버텼고, 스왑을 막자 OOM kill 이 반복되다 재시작 제한에 걸렸습니다. 파일 디스크립터 한도를 200 으로 낮추면 유휴 연결 250개에서 새 요청이 막혔고, 한도를 올려 복구했습니다. 디스크는 지운 파일을 프로세스가 쥐고 있으면 df 와 du 가 어긋난다는 것도 확인했습니다. 각각 진단 명령과 복구 절차를 런북으로 정리했습니다."

### 회상 질문 5개

<details><summary>1. (개념) cgroup 의 memory.events 에서 `max` 와 `oom_kill` 의 차이는?</summary>

`max` 는 메모리 상한에 닿은 횟수, `oom_kill` 은 실제로 OOM killer 가 프로세스를 죽인 횟수다. 스왑이 있으면 `max` 만 오른다.
</details>

<details><summary>2. (왜) 서비스의 fd 한도를 `ulimit -n` 으로 보면 안 되는 이유는?</summary>

`ulimit -n` 은 지금 셸의 한도다. 서비스는 systemd 의 LimitNOFILE 을 받으므로 `/proc/<PID>/limits` 를 봐야 한다.
</details>

<details><summary>3. (트레이드오프) fail2ban 의 한계는?</summary>

로그인 시도를 늦출 뿐 인증을 대신하지 않고, 관리자 본인 IP 가 차단될 수 있어 ignoreip 가 필요하다. 키 인증이 본체다.
</details>

<details><summary>4. (장애 상황) 서비스가 시작 직후 계속 죽고 `failed` 가 되면?</summary>

`journalctl -u` 로 원인 줄을 확인하고, 원인을 고친 뒤 `systemctl reset-failed` 로 시작 제한을 초기화하고 시작한다.
</details>

<details><summary>5. (내 프로젝트) 디스크 풀 시험에서 앱이 죽지 않았는데 문제가 없었나?</summary>

app.log 가 더 이상 늘지 않았고 journal 에 오류도 없었다. 파일 로그가 조용히 유실될 수 있어, 로그 디스크 사용률을 지표로 봐야 한다.
</details>

## 한계(정리)

- **컨테이너 기반이라 실제 베어메탈·클라우드 VM 운영이 아니다.** 커널은 Docker Desktop 의 리눅스 VM, 네트워크는 루프백·Docker 브리지, 디스크는 tmpfs, 부팅·디스크 파티션·SELinux/AppArmor·하드웨어·실제 NIC 는 다루지 않았다.
- ufw 는 Docker 의 포트 게시(NAT)를 거친 접근에 적용된 것이고, 실제 서버의 공인 IP 환경과 다를 수 있다. fail2ban 은 Docker 게이트웨이 IP 를 차단했다.
- tc 지연·손실은 루프백에만 걸었다(실제 구간별 지연과 다르다). 측정은 설정당 40회 안팎의 단일 실행이고 반복 편차는 재지 않았다.
- CPUQuota 시험은 호스트에서 Docker 포트 게시를 거치는 부하라 절대값에 그 구간이 섞인다.
- 장애 시험은 각 1~2회다. 디스크 풀에서 앱 로그 쓰기 실패가 조용히 사라지는 이유는 확인하지 못했다.
- 이 저장소의 코드·스크립트는 AI 코딩 도구와 함께 작성했다. 서류에는 직접 이해하고 설명할 수 있는 명령과 절차만 적는다.

## 재현

```bash
cd linuxops && cp ../target/mini-erp-0.1.0.jar app.jar     # feat/security 의 JAR
docker compose -f docker-compose.yml up -d --build
scripts/provision.sh                                       # 설정·서비스 기동(비밀값은 컨테이너 안에서 생성)
for s in inner_systemd inner_logrotate_cron inner_tls inner_tcp inner_netem; do docker cp scripts/$s.sh erp-linuxops:/tmp/; docker exec erp-linuxops bash /tmp/$s.sh; done
scripts/host_firewall.sh; scripts/host_ssh.sh; scripts/host_cpuquota.sh 1500
for s in inner_drill_port inner_drill_oom inner_drill_fd inner_drill_disk; do docker cp scripts/$s.sh erp-linuxops:/tmp/; docker exec erp-linuxops bash /tmp/$s.sh; done
```
