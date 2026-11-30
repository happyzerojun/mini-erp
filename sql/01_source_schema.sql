-- 원천(미니 ERP 수불·전표 스키마 기준). 가상 데이터다.
CREATE TABLE IF NOT EXISTS item (
  id bigserial PRIMARY KEY, code text NOT NULL UNIQUE, name text NOT NULL, standard_cost bigint NOT NULL);
CREATE TABLE IF NOT EXISTS stock_ledger (
  id bigserial PRIMARY KEY, item_id bigint NOT NULL, change_qty bigint NOT NULL, balance_after bigint NOT NULL,
  ref_type text NOT NULL, ref_no text NOT NULL, move_date date NOT NULL, created_at timestamptz NOT NULL, created_by text NOT NULL);
CREATE INDEX IF NOT EXISTS ix_ledger_move_date ON stock_ledger (move_date);
CREATE INDEX IF NOT EXISTS ix_ledger_item ON stock_ledger (item_id, id);
-- 현재고(수불 합과 같아야 한다)
CREATE TABLE IF NOT EXISTS stock (item_id bigint PRIMARY KEY, qty bigint NOT NULL);
CREATE TABLE IF NOT EXISTS journal_entry_line (
  id bigserial PRIMARY KEY, entry_date date NOT NULL, entry_no text NOT NULL, account_code text NOT NULL,
  debit bigint NOT NULL DEFAULT 0, credit bigint NOT NULL DEFAULT 0);
CREATE INDEX IF NOT EXISTS ix_jel_date ON journal_entry_line (entry_date);
-- 상류 시스템이 "그날 N 행을 보냈다"고 알려 주는 제어 테이블(도착 확인용)
CREATE TABLE IF NOT EXISTS source_control (move_date date PRIMARY KEY, expected_rows bigint NOT NULL, arrived_at timestamptz NOT NULL);
