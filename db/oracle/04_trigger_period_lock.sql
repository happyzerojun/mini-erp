-- 02번 트리거의 마감 경합 구멍을 막는 버전. 기간 행을 FOR UPDATE로 읽는다.
-- 마감 트랜잭션이 아직 커밋 전이면 전표 입력이 그 커밋까지 기다리고, 깨어난 뒤 CLOSED를 보고 거부한다.
-- 대가: 같은 달 전표 입력이 모두 기간 행 하나에서 직렬화된다(전표 처리량에 미치는 영향은 측정하지 않았다).
CREATE OR REPLACE TRIGGER trg_journal_entry_period_open
BEFORE INSERT ON journal_entry
FOR EACH ROW
DECLARE
  v_status accounting_period.status%TYPE;
BEGIN
  BEGIN
    SELECT status INTO v_status
      FROM accounting_period
     WHERE ym = :NEW.period_ym
       FOR UPDATE;
  EXCEPTION WHEN NO_DATA_FOUND THEN
    RETURN;
  END;
  IF v_status = 'CLOSED' THEN
    RAISE_APPLICATION_ERROR(-20423, '마감된 기간입니다: ' || :NEW.period_ym);
  END IF;
END;
/
