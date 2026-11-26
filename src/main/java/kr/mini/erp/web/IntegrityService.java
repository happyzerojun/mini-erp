package kr.mini.erp.web;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 운영 점검용 정합성 검사. runbook의 점검 절차가 이 결과를 쓴다. */
@Service
public class IntegrityService {
    private final JdbcTemplate jdbc;

    public IntegrityService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 현재고가 수불 이력 합과 다른 품목 */
    public List<Map<String, Object>> stockMismatches() {
        return jdbc.queryForList("""
                select s.item_id as itemId, s.qty as stockQty, coalesce(sum(l.change_qty), 0) as ledgerSum
                from stock s left join stock_ledger l on l.item_id = s.item_id
                group by s.item_id, s.qty
                having s.qty <> coalesce(sum(l.change_qty), 0)
                order by s.item_id""");
    }

    /** 차변합과 대변합이 다른 전표 */
    public List<Map<String, Object>> unbalancedEntries() {
        return jdbc.queryForList("""
                select entry_id as entryId, sum(debit) as debit, sum(credit) as credit
                from journal_line group by entry_id
                having sum(debit) <> sum(credit)
                order by entry_id""");
    }
}
