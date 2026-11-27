-- 전표·수불·감사 로그는 INSERT만 허용한다. 앱(JPA 리스너)을 우회한 SQL도 DB에서 막는다.
-- 테이블은 앱이 ddl-auto=update 로 먼저 만든 뒤 이 스크립트를 실행한다.

CREATE OR REPLACE TRIGGER trg_journal_entry_append_only
BEFORE UPDATE OR DELETE ON journal_entry
BEGIN
  RAISE_APPLICATION_ERROR(-20001, 'journal_entry는 수정·삭제할 수 없습니다(INSERT 전용)');
END;
/
CREATE OR REPLACE TRIGGER trg_journal_line_append_only
BEFORE UPDATE OR DELETE ON journal_line
BEGIN
  RAISE_APPLICATION_ERROR(-20001, 'journal_line은 수정·삭제할 수 없습니다(INSERT 전용)');
END;
/
CREATE OR REPLACE TRIGGER trg_stock_ledger_append_only
BEFORE UPDATE OR DELETE ON stock_ledger
BEGIN
  RAISE_APPLICATION_ERROR(-20001, 'stock_ledger는 수정·삭제할 수 없습니다(INSERT 전용)');
END;
/
CREATE OR REPLACE TRIGGER trg_audit_log_append_only
BEFORE UPDATE OR DELETE ON audit_log
BEGIN
  RAISE_APPLICATION_ERROR(-20001, 'audit_log는 수정·삭제할 수 없습니다(INSERT 전용)');
END;
/

-- 마감한 달에는 전표를 새로 넣을 수 없다.
-- 주의: 트리거는 다른 세션이 아직 커밋하지 않은 마감을 보지 못한다(READ COMMITTED).
-- 마감 트랜잭션과 전표 입력이 동시에 도는 경우는 실험 2에서 따로 확인한다.
CREATE OR REPLACE TRIGGER trg_journal_entry_period_open
BEFORE INSERT ON journal_entry
FOR EACH ROW
DECLARE
  v_closed NUMBER;
BEGIN
  SELECT COUNT(*) INTO v_closed
    FROM accounting_period
   WHERE ym = :NEW.period_ym AND status = 'CLOSED';
  IF v_closed > 0 THEN
    RAISE_APPLICATION_ERROR(-20423, '마감된 기간입니다: ' || :NEW.period_ym);
  END IF;
END;
/
