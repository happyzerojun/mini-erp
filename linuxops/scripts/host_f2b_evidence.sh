#!/usr/bin/env bash
# fail2ban 차단 중의 상태를 증거로 남긴다: 3번 실패 → 차단 → nft 집합과 접속 결과 → 해제.
cd "$(dirname "$0")/.."
C=erp-linuxops
S=(ssh -p 18022 -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR -o ConnectTimeout=4)
docker exec $C fail2ban-client unban --all >/dev/null 2>&1
t0=$(date +%s)
for i in 1 2 3; do "${S[@]}" -o BatchMode=yes -o PubkeyAuthentication=no baduser@127.0.0.1 true >/dev/null 2>&1; done
for i in $(seq 1 15); do b=$(docker exec $C fail2ban-client status sshd | grep "Currently banned" | awk '{print $NF}'); [ "$b" != 0 ] && break; sleep 1; done
echo "첫 시도부터 차단까지: $(( $(date +%s) - t0 ))초 (Currently banned=$b)"
docker exec $C bash -c 'fail2ban-client status sshd | grep -E "Total failed|Banned IP"; nft list set inet f2b-table addr-set-sshd | grep -E "elements|172" | head -2'
"${S[@]}" -i id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes ops@127.0.0.1 'echo LOGIN-OK' 2>&1 | tail -1; echo "차단 중 올바른 키로 접속: exit=${PIPESTATUS[0]}"
docker exec $C fail2ban-client unban --all >/dev/null
"${S[@]}" -i id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes ops@127.0.0.1 'echo LOGIN-OK' 2>&1 | tail -1; echo "해제 후 접속: exit=${PIPESTATUS[0]}"
