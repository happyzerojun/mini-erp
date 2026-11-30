#!/usr/bin/env bash
# 병목 실험용: 품목 200개에 수불을 N 건씩 미리 쌓는다(잔고는 누적 합). 사용: seed_ledger.sh <N>
set -euo pipefail
cd "$(dirname "$0")/../.."
N="${1:-20000}"
docker exec -i erp-jvmload-db psql -q -U erp -d erp <<SQL
DELETE FROM stock_ledger WHERE created_by = 'seed';
DELETE FROM stock WHERE item_id IN (SELECT id FROM item WHERE code LIKE 'LTX-%');
DELETE FROM item WHERE code LIKE 'LTX-%';
INSERT INTO item (code, name, standard_cost) SELECT 'LTX-' || g, 'seed' || g, 1000 FROM generate_series(0, 199) g;
INSERT INTO stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by)
  SELECT i.id, 1, g, 'RECEIPT', 'SEED-' || g, current_date, now(), 'seed' FROM item i, generate_series(1, $N) g WHERE i.code LIKE 'LTX-%';
INSERT INTO stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by)
  SELECT id, 50000000, $N + 50000000, 'RECEIPT', 'SEED-BIG', current_date, now(), 'seed' FROM item WHERE code LIKE 'LTX-%';
INSERT INTO stock (item_id, qty, version) SELECT id, $N + 50000000, 0 FROM item WHERE code LIKE 'LTX-%';
ANALYZE stock_ledger;
SQL
docker exec erp-jvmload-db psql -U erp -d erp -At -c "SELECT json_agg(id ORDER BY id) FROM item WHERE code LIKE 'LTX-%'" > jvmload/results/ids.json
echo "seeded N=$N, ids: $(python3 -c "import json;print(len(json.load(open('jvmload/results/ids.json'))))")"
