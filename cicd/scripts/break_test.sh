#!/usr/bin/env bash
# 망가뜨리기 1: 일부러 실패하는 테스트를 푸시한다. 이미지 푸시·매니페스트 커밋·배포가 일어나지 않아야 한다.
cd "$(dirname "$0")/../.."
set -a; . cicd/.env.local; set +a
J() { curl -s -u "admin:$JENKINS_ADMIN_PASSWORD" "$1"; }
OUT=results/cicd/break1_test_failure.txt; : > "$OUT"
say() { echo "$*" | tee -a "$OUT"; }
before_tags=$(curl -s localhost:15050/v2/mini-erp/tags/list | python3 -c "import sys,json;print(len(json.load(sys.stdin)['tags']))")
before_img=$(kubectl -n erp get deploy mini-erp -o jsonpath='{.spec.template.spec.containers[0].image}')
before_head=$(curl -s -u "ci-bot:$GITEA_PASSWORD" 'localhost:13000/api/v1/repos/ci-bot/mini-erp/commits?sha=feat/cicd&limit=1' | python3 -c "import sys,json;print(json.load(sys.stdin)[0]['sha'][:8])")
say "전: 레지스트리 태그 ${before_tags}개, 배포 이미지 ${before_img}, Gitea head ${before_head}"
mkdir -p src/test/java/kr/mini/erp
cat > src/test/java/kr/mini/erp/DeployGateTest.java <<'JAVA'
package kr.mini.erp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 망가뜨리기 실험용. 일부러 실패한다. */
class DeployGateTest {
    @Test
    void 일부러_실패() { assertEquals(2, 1 + 0); }
}
JAVA
git pull -q --rebase gitea feat/cicd; git add src/test; git commit -qm "test: 일부러 실패하는 테스트(배포 차단 확인)"; git push -q gitea feat/cicd; T0=$(date +%s)
say "푸시 $(git rev-parse --short=8 HEAD)"
N0=$(J 'http://localhost:18080/job/mini-erp/lastBuild/api/json?tree=number' | python3 -c "import sys,json;print(json.load(sys.stdin)['number'])")
for i in $(seq 1 90); do
  r=$(J 'http://localhost:18080/job/mini-erp/lastBuild/api/json?tree=number,building,result')
  n=$(echo "$r" | python3 -c "import sys,json;d=json.load(sys.stdin);print(d['number'] if not d['building'] and d['result'] else 0)")
  [ "$n" -gt "$N0" ] && break; sleep 3
done
say "빌드 #$n 결과: $(echo "$r" | python3 -c "import sys,json;print(json.load(sys.stdin)['result'])") ($(( $(date +%s) - T0 ))초 뒤)"
J "http://localhost:18080/job/mini-erp/$n/consoleText" | grep -E "Tests run:.*Fail|FAIL|Stage \"(Build jar|Image|Scan|Push|Update)" | sed 's/^\[[^]]*\] //' | cut -c1-140 | sort -u | head -12 | tee -a "$OUT"
sleep 20
after_tags=$(curl -s localhost:15050/v2/mini-erp/tags/list | python3 -c "import sys,json;print(len(json.load(sys.stdin)['tags']))")
after_img=$(kubectl -n erp get deploy mini-erp -o jsonpath='{.spec.template.spec.containers[0].image}')
after_head=$(curl -s -u "ci-bot:$GITEA_PASSWORD" 'localhost:13000/api/v1/repos/ci-bot/mini-erp/commits?sha=feat/cicd&limit=1' | python3 -c "import sys,json;d=json.load(sys.stdin)[0];print(d['sha'][:8],d['commit']['author']['name'])")
say "후: 레지스트리 태그 ${after_tags}개, 배포 이미지 ${after_img}, Gitea head ${after_head}"
