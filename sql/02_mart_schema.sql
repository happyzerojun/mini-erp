-- 마트(erp_mart). 일별 품목 집계와 일별 계정 집계. 날짜가 키라서 날짜 단위로 지우고 다시 넣을 수 있다.
CREATE TABLE IF NOT EXISTS stg_ledger (
  ds date NOT NULL, id bigint NOT NULL, item_id bigint NOT NULL, change_qty bigint NOT NULL, balance_after bigint NOT NULL,
  ref_type text NOT NULL, ref_no text NOT NULL, move_date date NOT NULL, created_at timestamptz NOT NULL, created_by text NOT NULL);
CREATE INDEX IF NOT EXISTS ix_stg_ds ON stg_ledger (ds);
CREATE TABLE IF NOT EXISTS stg_journal (
  ds date NOT NULL, id bigint NOT NULL, entry_date date NOT NULL, entry_no text NOT NULL, account_code text NOT NULL, debit bigint NOT NULL, credit bigint NOT NULL);
CREATE INDEX IF NOT EXISTS ix_stgj_ds ON stg_journal (ds);
CREATE TABLE IF NOT EXISTS mart_daily_item (
  move_date date NOT NULL, item_id bigint NOT NULL, received_qty bigint NOT NULL, shipped_qty bigint NOT NULL,
  moves int NOT NULL, closing_qty bigint NOT NULL, loaded_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (move_date, item_id));
CREATE TABLE IF NOT EXISTS mart_daily_journal (
  entry_date date NOT NULL, account_code text NOT NULL, debit_total bigint NOT NULL, credit_total bigint NOT NULL,
  lines int NOT NULL, loaded_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (entry_date, account_code));
CREATE TABLE IF NOT EXISTS dq_result (
  id bigserial PRIMARY KEY, ds date NOT NULL, run_id text NOT NULL, check_name text NOT NULL, passed boolean NOT NULL,
  detail text NOT NULL, checked_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE IF NOT EXISTS pipeline_alert (
  id bigserial PRIMARY KEY, at timestamptz NOT NULL DEFAULT now(), dag_id text NOT NULL, task_id text, run_id text, ds text,
  try_number int, kind text NOT NULL, message text NOT NULL);
CREATE TABLE IF NOT EXISTS load_audit (
  id bigserial PRIMARY KEY, ds date NOT NULL, run_id text NOT NULL, mode text NOT NULL, ledger_rows int NOT NULL, mart_rows int NOT NULL,
  loaded_at timestamptz NOT NULL DEFAULT now());
-- 망가뜨리기 1 에서만 쓴다: 기본키 없는 비멱등(append) 적재 대상
CREATE TABLE IF NOT EXISTS mart_daily_item_naive (
  move_date date NOT NULL, item_id bigint NOT NULL, received_qty bigint NOT NULL, shipped_qty bigint NOT NULL,
  moves int NOT NULL, closing_qty bigint NOT NULL, loaded_at timestamptz NOT NULL DEFAULT now());
