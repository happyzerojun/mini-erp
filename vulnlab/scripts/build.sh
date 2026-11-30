#!/usr/bin/env bash
# 취약 버전(Spring Boot 3.4.1)과 수정 버전(3.5.16)의 JAR·이미지를 만든다.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}
mkdir -p build
for v in "vuln 3.4.1" "fixed 3.5.16"; do
  set -- $v
  mvn -q -DskipTests -Dboot.version=$2 clean package
  cp target/vulnlab-0.1.0.jar build/vulnlab-$1.jar
  docker build -q --build-arg JAR=build/vulnlab-$1.jar -t vulnlab:$1 . >/dev/null
done
echo built
