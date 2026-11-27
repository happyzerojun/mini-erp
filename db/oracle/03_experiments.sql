-- 실험 1. 행 잠금 동작 비교. 세션 A와 B를 SQL 클라이언트 두 개로 연다(DBeaver 등).
-- 준비: INSERT INTO item ... 로 품목과 stock 행을 만든 뒤 item_id = 1 로 가정한다.

-- [세션 A] 잠그고 커밋하지 않는다
SELECT * FROM stock WHERE item_id = 1 FOR UPDATE;

-- [세션 B-1] 기본: A가 커밋할 때까지 무한 대기한다
SELECT * FROM stock WHERE item_id = 1 FOR UPDATE;
-- [세션 B-2] 즉시 실패해야 한다 (ORA-00054)
SELECT * FROM stock WHERE item_id = 1 FOR UPDATE NOWAIT;
-- [세션 B-3] 3초 기다린 뒤 실패한다. 23ai 실측에서는 ORA-00054가 나왔다
SELECT * FROM stock WHERE item_id = 1 FOR UPDATE WAIT 3;
-- [세션 B-4] 잠긴 행을 건너뛰고 0건을 돌려받아야 한다
SELECT * FROM stock WHERE item_id = 1 FOR UPDATE SKIP LOCKED;

-- 실험 2. 마감 경합: 세션 A가 마감을 커밋하기 전에 세션 B가 같은 달 전표를 넣는다.
-- [세션 A] UPDATE accounting_period SET status = 'CLOSED' WHERE ym = '2026-11';  -- 커밋 전
-- [세션 B] journal_entry INSERT (period_ym = '2026-11')  -- 트리거가 통과하는지 본다
-- [세션 A] COMMIT;
-- 결과는 실측 후 README에 그대로 적는다.

-- 실험 3. 실행계획과 인덱스
EXPLAIN PLAN FOR
SELECT * FROM stock_ledger WHERE item_id = 1 ORDER BY id DESC FETCH FIRST 20 ROWS ONLY;
SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY);
