# 런북 5: SSH 하드닝 적용과 확인

적용(`conf/sshd-hardened.conf`): 비밀번호·키보드 대화형 인증 끔, root 로그인 차단, `MaxAuthTries 3`, `LoginGraceTime 20`, `AllowUsers ops`.

```bash
sshd -t                         # 문법 검사(실패하면 reload 하지 않는다)
systemctl reload ssh            # 기존 접속은 유지된다. 새 세션부터 적용
sshd -T | grep -E "passwordauthentication|permitrootlogin|maxauthtries|allowusers"
ssh -o PubkeyAuthentication=no -o BatchMode=yes ops@host true    # "Permission denied (publickey)." 만 보이면 비밀번호 방식이 꺼진 것
```

반드시 먼저 키 로그인을 성공해 둔 다른 세션을 열어 둔 채로 적용한다(잠김 방지).

## 적용 전후(`results/ssh_hardening.txt`)

| 확인 | 전 | 후 |
|---|---|---|
| `sshd -T` | passwordauthentication yes, permitrootlogin yes, maxauthtries 6 | no, no, 3, allowusers ops |
| 제안되는 인증 방식 | `Permission denied (publickey,password).` | `Permission denied (publickey).` |
| ops 비밀번호 로그인 | 성공 | 거절 |
| root 비밀번호 로그인 | 성공 | 거절 |
| ops 키 로그인 | 성공 | 성공 |
| root 키 로그인 | 성공 | 거절 |

## fail2ban(`conf/fail2ban-jail.local`: maxretry 3, findtime 60초, bantime 120초, systemd 백엔드, aggressive 모드)

- 잘못된 사용자로 접속 시도 → 3회 실패 뒤 차단(`fail2ban.actions ... Ban 172.28.0.1`). 첫 시도에서 차단까지 1초(한 번), 약 6초(한 번).
- 차단 방식: nftables 집합 `addr-set-sshd` 에 IP 가 들어가고 22번 포트로 오는 패킷을 `reject with icmp port-unreachable`.
- 차단 중 올바른 키로 접속해도 거절(exit 255). `fail2ban-client unban --all` 후 정상(exit 0).
- 차단된 IP 는 Docker 브리지 게이트웨이(172.28.0.1)였다. 실제 서버라면 클라이언트의 공인 IP 가 보인다.

## 주의

- fail2ban 은 로그인 시도를 늦추는 것이지 취약한 인증을 대신하지 않는다. 키 인증이 본체다.
- 관리자 접속 IP 를 `ignoreip` 에 넣는다(본인이 차단되지 않게).
