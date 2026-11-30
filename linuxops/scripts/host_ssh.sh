#!/usr/bin/env bash
# 호스트에서 실행: SSH 하드닝 전후 비교와 fail2ban 동작 확인. 비밀번호는 컨테이너 안 파일에서 읽어 메모리로만 쓰고 저장하지 않는다.
cd "$(dirname "$0")/.."
C=erp-linuxops
SSHB="ssh -p 18022 -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR -o ConnectTimeout=5"
pwlogin() { # user: 비밀번호 로그인 시도
  pw=$(docker exec $C cat /root/.$1_pw | cut -d: -f2); ask=$(mktemp); printf '#!/bin/sh\necho %s\n' "$pw" > "$ask"; chmod 700 "$ask"
  SSH_ASKPASS="$ask" SSH_ASKPASS_REQUIRE=force DISPLAY=x $SSHB -o PubkeyAuthentication=no -o PreferredAuthentications=password -o NumberOfPasswordPrompts=1 $1@127.0.0.1 'echo LOGIN-OK $(whoami)' 2>&1 | tail -1; rm -f "$ask"
}
keylogin() { $SSHB -i id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes $1@127.0.0.1 'echo LOGIN-OK $(whoami)' 2>&1 | tail -1; }
report() {
  echo "  sshd 유효 설정: $(docker exec $C sshd -T 2>/dev/null | grep -E '^(passwordauthentication|permitrootlogin|maxauthtries|pubkeyauthentication|allowusers) ' | tr '\n' ' ')"
  echo "  제안되는 인증 방식: $($SSHB -o BatchMode=yes -o PubkeyAuthentication=no ops@127.0.0.1 true 2>&1 | tail -1)"
  echo "  ops 비밀번호 로그인: $(pwlogin ops)"
  echo "  root 비밀번호 로그인: $(pwlogin root)"
  echo "  ops 키 로그인: $(keylogin ops)"
  echo "  root 키 로그인: $(keylogin root)"
}
echo "## 하드닝 전"; report
docker cp conf/sshd-hardened.conf $C:/etc/ssh/sshd_config.d/10-lab.conf; docker exec $C bash -c 'chown root:root /etc/ssh/sshd_config.d/10-lab.conf; sshd -t && systemctl reload ssh'
echo "## 하드닝 후"; report
echo "## fail2ban: 설정 적용"
docker cp conf/fail2ban-jail.local $C:/etc/fail2ban/jail.local; docker exec $C bash -c 'chown root:root /etc/fail2ban/jail.local; systemctl enable --now fail2ban >/dev/null 2>&1; systemctl restart fail2ban; sleep 4; fail2ban-client status sshd | sed -n 1,8p'
echo "## fail2ban: 잘못된 사용자로 6회 접속 시도(3회 실패 시 차단 예정)"
t0=$(date +%s)
for i in 1 2 3 4 5 6; do $SSHB -o BatchMode=yes -o PubkeyAuthentication=no baduser@127.0.0.1 true >/dev/null 2>&1; echo "  시도 $i: exit=$? (+$(( $(date +%s) - t0 ))s)"; sleep 1; done
sleep 3
docker exec $C bash -c 'fail2ban-client status sshd | sed -n 3,9p; journalctl -u fail2ban --no-pager -o short-iso | grep -E "Ban|Found" | tail -5 | cut -c1-150'
echo "  차단 규칙(iptables):"; docker exec $C bash -c 'iptables -S | grep -E "f2b" | head -4'
echo "  차단 중 올바른 키로 접속 시도: $($SSHB -i id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=4 ops@127.0.0.1 'echo LOGIN-OK' 2>&1 | tail -1)"
ip=$(docker exec $C fail2ban-client status sshd | grep "Banned IP list" | sed 's/.*:\s*//' | awk '{print $1}')
docker exec $C fail2ban-client set sshd unbanip "$ip" >/dev/null 2>&1
echo "  수동 해제 후 키 접속: $(keylogin ops)"
