# systemd 가 PID 1 인 시험용 Ubuntu 서버. 실제 서버가 아니라 컨테이너라는 한계가 있다(docs/LINUX-OPS.md).
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
# ports.ubuntu.com 에 이 환경에서 접속이 안 돼서(원인 미확인) 국내 미러로 바꾼다.
RUN sed -i 's|http://ports.ubuntu.com/ubuntu-ports|http://ftp.kaist.ac.kr/ubuntu-ports|g' /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update && apt-get install -y --no-install-recommends \
      systemd systemd-sysv dbus openjdk-21-jre-headless nginx openssh-server fail2ban ufw iptables nftables \
      tcpdump iproute2 net-tools curl ca-certificates logrotate cron sudo lsof psmisc procps stress-ng kmod \
      openssl iputils-ping netcat-openbsd less vim-tiny \
 && rm -rf /var/lib/apt/lists/* \
 && systemctl mask systemd-udevd.service systemd-udevd-kernel.socket systemd-udevd-control.socket getty.target console-getty.service \
 && useradd --system --home /opt/erp --shell /usr/sbin/nologin erp && mkdir -p /opt/erp /var/log/erp /var/lib/erp && chown -R erp:erp /opt/erp /var/log/erp /var/lib/erp
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
