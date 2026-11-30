#!/usr/bin/env bash
# 앱을 호스트에서 띄운다. 환경 변수로 풀·톰캣·JVM 옵션을 바꾼다.
#   DB_POOL(기본 40) TOMCAT_THREADS(기본 200) JAVA_OPTS_EXTRA (예: JFR 옵션) PORT(기본 18480)
set -euo pipefail
cd "$(dirname "$0")/../.."
ENVF=jvmload/.env.local
[ -f "$ENVF" ] || printf 'ERP_JWT_SECRET=%s\nERP_ADMIN_PASSWORD=%s\n' "$(openssl rand -hex 32)" "$(openssl rand -hex 12)" > "$ENVF"
set -a; . "$ENVF"; set +a
export SPRING_PROFILES_ACTIVE=postgres DB_URL=jdbc:postgresql://localhost:15444/erp DB_USER=erp DB_PASSWORD=erp DDL_AUTO=update
export DB_POOL="${DB_POOL:-40}" SERVER_TOMCAT_THREADS_MAX="${TOMCAT_THREADS:-200}" SERVER_TOMCAT_MBEANREGISTRY_ENABLED=true
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
exec "$JAVA_HOME/bin/java" -Xms1g -Xmx1g ${JAVA_OPTS_EXTRA:-} -jar "${JAR:-target/mini-erp-0.1.0.jar}" --server.port="${PORT:-18480}"
