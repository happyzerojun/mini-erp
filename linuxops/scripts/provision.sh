#!/usr/bin/env bash
# 컨테이너 안에 설정을 넣고 서비스를 올린다. 비밀값(JWT 키, 관리자 비밀번호, ops·root 비밀번호)은 컨테이너 안에서 무작위로 만든다.
set -euo pipefail
cd "$(dirname "$0")/.."
C=erp-linuxops
x() { docker exec "$C" bash -c "$1"; }
[ -f id_ed25519 ] || ssh-keygen -q -t ed25519 -N "" -f id_ed25519 -C linuxops-lab
docker cp conf/erp.service $C:/etc/systemd/system/erp.service
docker cp conf/nginx-erp.conf $C:/etc/nginx/conf.d/erp.conf
docker cp conf/logrotate-erp $C:/etc/logrotate.d/erp
docker cp conf/cron-erp $C:/etc/cron.d/erp-health
docker cp conf/fail2ban-jail.local $C:/etc/fail2ban/jail.local
docker cp conf/sshd-before.conf $C:/etc/ssh/sshd_config.d/10-lab.conf
docker cp id_ed25519.pub $C:/tmp/lab.pub
x 'chown root:root /etc/cron.d/erp-health /etc/logrotate.d/erp /etc/systemd/system/erp.service /etc/nginx/conf.d/erp.conf /etc/fail2ban/jail.local /etc/ssh/sshd_config.d/10-lab.conf   # docker cp 는 호스트 uid 로 만든다. cron·logrotate 는 root 소유가 아니면 무시한다
chmod 644 /etc/cron.d/erp-health /etc/logrotate.d/erp; rm -f /etc/nginx/sites-enabled/default
mkdir -p /etc/erp /etc/nginx/tls /var/run/sshd
[ -f /etc/erp/erp.env ] || { printf "ERP_JWT_SECRET=%s\nERP_ADMIN_PASSWORD=%s\n" "$(openssl rand -hex 32)" "$(openssl rand -hex 12)" > /etc/erp/erp.env; chmod 600 /etc/erp/erp.env; }
[ -f /etc/nginx/tls/erp.crt ] || openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=erp-server" -keyout /etc/nginx/tls/erp.key -out /etc/nginx/tls/erp.crt 2>/dev/null
id ops >/dev/null 2>&1 || useradd -m -s /bin/bash ops
echo "ops:$(openssl rand -hex 8)" > /root/.ops_pw; chpasswd < /root/.ops_pw; echo "root:$(openssl rand -hex 8)" > /root/.root_pw; chpasswd < /root/.root_pw; chmod 600 /root/.*_pw
for u in ops root; do h=$(getent passwd $u | cut -d: -f6); mkdir -p $h/.ssh; cp /tmp/lab.pub $h/.ssh/authorized_keys; chmod 700 $h/.ssh; chmod 600 $h/.ssh/authorized_keys; chown -R $u:$u $h/.ssh; done
systemctl daemon-reload; systemctl enable --now erp nginx ssh cron >/dev/null 2>&1; systemctl restart ssh'
echo "provisioned"
