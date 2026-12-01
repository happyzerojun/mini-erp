#!/usr/bin/env bash
# 실험을 순서대로 실행한다(Docker 한 번에 한 작업). 사용: scripts/run_all.sh E1 E2a OC1 QA B1a ...
cd "$(dirname "$0")/.."
for e in "$@"; do
  case $e in
    Q*) uv run --no-project python scripts/quality.py "${e#Q}" > "results/$e.out" 2>&1 ;;
    OC*) uv run --no-project python scripts/oncall.py "$e" > "results/$e.out" 2>&1 ;;
    B*) uv run --no-project python scripts/breakit.py "$e" > "results/$e.out" 2>&1 ;;
    *) uv run --no-project python scripts/chaos.py "$e" > "results/$e.out" 2>&1 ;;
  esac
done
