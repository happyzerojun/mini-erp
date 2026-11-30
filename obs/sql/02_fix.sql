-- 개선: C1 은 기간 인덱스(필요한 컬럼을 INCLUDE 해 index-only scan), C3 는 pg_trgm GIN. C2 는 코드(keyset)로 개선.
\timing on
CREATE INDEX IF NOT EXISTS ix_ledger_move_date ON stock_ledger (move_date) INCLUDE (item_id, change_qty);
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS ix_item_name_trgm ON item USING gin (name gin_trgm_ops);
VACUUM (ANALYZE) stock_ledger;
ANALYZE item;
SELECT indexrelname, pg_size_pretty(pg_relation_size(indexrelid)) AS size FROM pg_stat_user_indexes
 WHERE indexrelname IN ('ix_ledger_move_date', 'ix_item_name_trgm', 'ix_ledger_item_id');
