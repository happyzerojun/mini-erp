-- 슬로 쿼리 실험용 가상 데이터. 품목 5만 개, 수불 이력 200만 건(한 품목에 30만 건 몰아 둠).
-- 실행: docker exec -i erp-obs-db psql -U erp -d erp < obs/sql/01_seed.sql
\set ON_ERROR_STOP on
INSERT INTO item (code, name, standard_cost)
SELECT 'S' || lpad(g::text, 6, '0'),
       (ARRAY['볼트','너트','베어링','모터','센서','케이블','밸브','필터','기어','스위치'])[1 + g % 10] || ' ' ||
       (ARRAY['소형','대형','방수','고온','정밀','표준','경량','강화'])[1 + (g / 10) % 8] || ' ' || lpad(g::text, 6, '0'),
       1000 + (g % 50) * 100
FROM generate_series(1, 50000) g
ON CONFLICT (code) DO NOTHING;

SELECT min(id) AS hot_id, max(id) AS max_id FROM item WHERE code LIKE 'S%' \gset

INSERT INTO stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by)
SELECT CASE WHEN g <= 300000 THEN :hot_id ELSE :hot_id + 1 + (random() * (:max_id - :hot_id - 1))::int END,
       1 + (random() * 9)::int, g, 'RECEIPT', 'SEED-' || g,
       date '2024-01-01' + (random() * 1000)::int, now(), 'seed'
FROM generate_series(1, 2000000) g;

ANALYZE item; ANALYZE stock_ledger;
SELECT :hot_id AS hot_item_id;
SELECT relname, n_live_tup FROM pg_stat_user_tables WHERE relname IN ('item', 'stock_ledger');
SELECT pg_size_pretty(pg_total_relation_size('stock_ledger')) AS ledger_size;
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
