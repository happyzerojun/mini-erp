# 런북 1: 포트 점유(서비스가 시작되지 않는다)

증상: `systemctl status erp` 가 `activating (auto-restart)` 와 `Result=exit-code` 를 반복한다. journal 에 `Web server failed to start. Port 18480 was already in use.`

## 진단 (3가지 중 아무거나, 결과가 같다)

```bash
ss -ltnp 'sport = :18480'            # LISTEN ... users:(("nc",pid=10766,fd=3))
lsof -nP -iTCP:18480 -sTCP:LISTEN    # COMMAND PID USER ... TCP *:18480 (LISTEN)
fuser -v 18480/tcp                   # USER PID ACCESS COMMAND
journalctl -u erp -o cat --since -5min | grep -i "already in use"
```

## 복구

```bash
kill <PID>                           # 점유 프로세스 종료(무엇인지 확인한 뒤)
systemctl reset-failed erp           # 실패 상태/시작 제한 초기화
systemctl start erp
```

실측(`results/drill_port.txt`): 시작 14초 뒤 `activating (auto-restart)`, 복구 명령 후 응답까지 4.5초.

## 예방과 주의

- 점유 프로세스가 무엇인지 모르고 `kill -9` 하지 않는다(다른 서비스일 수 있다).
- 같은 앱이 이중으로 떠 있는 경우(수동 실행 + systemd)가 흔하다. 수동 실행을 하지 않는다.
- 앱 바인드 주소를 `127.0.0.1` 로 두고 nginx 만 외부에 열면 외부에서 직접 점유할 일이 줄어든다(이번 시험에서는 방화벽 시험을 위해 일부러 `0.0.0.0` 이었다).
