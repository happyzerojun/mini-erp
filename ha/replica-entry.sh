#!/bin/bash
# 데이터 디렉터리가 비어 있으면 primary 에서 basebackup 으로 복제본을 만든 뒤 일반 postgres 로 뜬다.
set -e
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  mkdir -p "$PGDATA" && chown postgres:postgres "$PGDATA" && chmod 700 "$PGDATA"
  until pg_isready -h pg1 -U postgres -q; do sleep 1; done
  gosu postgres pg_basebackup -d "host=pg1 user=repl password=repl" -D "$PGDATA" -R -X stream -c fast
fi
exec docker-entrypoint.sh "$@"
