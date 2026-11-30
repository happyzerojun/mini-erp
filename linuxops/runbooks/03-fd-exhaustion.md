# 런북 3: 파일 디스크립터 소진("Too many open files")

## 증상

- 새 요청이 시간 초과, 기존 연결은 정상. journal 에 `Socket accept failed ... Too many open files`.

## 진단

```bash
pid=$(systemctl show -p MainPID --value erp)
grep -i "open files" /proc/$pid/limits       # Max open files 200 200 files  ← 이 프로세스의 실제 한도
ls /proc/$pid/fd | wc -l                      # 현재 사용 수
lsof -p $pid | awk 'NR>1 {print $5}' | sort | uniq -c | sort -rn | head   # 종류별(REG/IPv4/unix...)
ss -tan state established '( sport = :18480 )' | wc -l                  # 연결 수
journalctl -u erp -o cat --since -10min | grep -iE "Too many open files|accept failed"
systemctl show erp -p LimitNOFILE            # 유닛에 설정된 값
```

주의: `ulimit -n` 은 지금 셸의 값이다. 서비스의 한도는 반드시 `/proc/<PID>/limits` 로 본다.

## 복구

```bash
systemctl edit erp      # [Service] LimitNOFILE=65536
systemctl daemon-reload && systemctl restart erp
grep -i "open files" /proc/$(systemctl show -p MainPID --value erp)/limits   # 반영 확인
```

## 실측(`results/drill_fd.txt`)

LimitNOFILE=200, 유휴 시 fd=13. 유휴 TCP 연결을 N 개 열고 새 요청을 보냈다.

| 유휴 연결 | 앱 fd | 새 요청 |
|---|---|---|
| 50 | 64 | 200 |
| 100 | 113 | 200 |
| 150 | 163 | 200 |
| 250 | 200(한도) | 실패(시간 초과/거절), journal 에 `Socket accept failed` |

LimitNOFILE=65536 으로 올린 뒤 같은 공격: 250개, 1,000개 모두 새 요청 200. 복구(설정 변경~응답) 6.8초.

연결 하나가 fd 하나를 쓴다(앱 fd ≈ 연결 수 + 13). 한도를 넘으면 커널은 연결을 받아 두지만(established=250) 앱이 accept 를 못 한다.

## 예방

- 유닛에 `LimitNOFILE` 을 명시한다(기본값은 환경마다 다르다). 이번 시험의 정상 값은 65536.
- 앱의 최대 연결 수(톰캣 `max-connections`)와 한도를 같이 본다.
- fd 사용 수를 지표로 본다(`process_files_open_files` 등).
