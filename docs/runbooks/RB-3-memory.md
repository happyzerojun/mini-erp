# RB-3 메모리 (MemoryLeakSuspected / OOM 재시작)

1. 추세: `process_resident_memory_bytes{job="api"}` 가 계속 오르는가. 한도는 256MiB.
2. 재시작 이력: `docker inspect -f '{{.State.OOMKilled}} {{.RestartCount}}' incident-api-1`
3. 최근 배포와 연관: 누수 릴리스를 의심하면 이전 릴리스로 되돌린다: `docker compose up -d --force-recreate api`(환경변수 `LEAK_KB_PER_REQUEST` 없이).
4. 확인: 메모리 추세가 평평해지고 `MemoryLeakSuspected` 가 resolved.
