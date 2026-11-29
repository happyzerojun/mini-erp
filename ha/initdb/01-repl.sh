#!/bin/bash
set -e
psql -v ON_ERROR_STOP=1 -U postgres <<SQL
create role repl with replication login password 'repl';
SQL
echo "host replication repl all scram-sha-256" >> "$PGDATA/pg_hba.conf"
