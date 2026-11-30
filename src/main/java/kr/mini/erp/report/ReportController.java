package kr.mini.erp.report;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관측성 2단계의 슬로 쿼리 실험용 조회 API. 일부러 튜닝 전 형태(기간 필터, OFFSET 페이징, 부분 일치 검색)로 두었다.
 * 개선은 인덱스(sql/ 디렉터리)와 keyset 엔드포인트로 한다.
 */
@RestController
@RequestMapping("/api")
public class ReportController {

    private final JdbcTemplate jdbc;

    public ReportController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 기간별 품목 수불 합계 상위 20개. move_date 조건으로 거른 뒤 품목별로 묶는다. */
    @GetMapping("/reports/ledger-summary")
    public List<Map<String, Object>> ledgerSummary(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        return jdbc.queryForList("""
                SELECT item_id, count(*) AS moves, sum(change_qty) AS net_qty
                FROM stock_ledger WHERE move_date BETWEEN ? AND ?
                GROUP BY item_id ORDER BY moves DESC, item_id LIMIT 20""", from, to);
    }

    /** OFFSET 페이징. 뒤 페이지일수록 앞의 행을 읽고 버리는 비용이 커진다. */
    @GetMapping("/stock-ledger/page")
    public List<Map<String, Object>> page(@RequestParam long itemId, @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "50") int size) {
        int s = Math.min(Math.max(size, 1), 200);
        return jdbc.queryForList("""
                SELECT id, change_qty, balance_after, ref_type, move_date FROM stock_ledger
                WHERE item_id = ? ORDER BY id LIMIT ? OFFSET ?""", itemId, s, (long) Math.max(page, 0) * s);
    }

    /** keyset 페이징. 마지막으로 본 id 다음부터 읽는다. (item_id, id) 인덱스를 그대로 탄다. */
    @GetMapping("/stock-ledger/keyset")
    public List<Map<String, Object>> keyset(@RequestParam long itemId, @RequestParam(defaultValue = "0") long afterId,
                                            @RequestParam(defaultValue = "50") int size) {
        int s = Math.min(Math.max(size, 1), 200);
        return jdbc.queryForList("""
                SELECT id, change_qty, balance_after, ref_type, move_date FROM stock_ledger
                WHERE item_id = ? AND id > ? ORDER BY id LIMIT ?""", itemId, afterId, s);
    }

    /** 품목명 부분 일치 검색. 앞쪽 와일드카드(%q%)라 일반 B-tree 인덱스를 못 쓴다. */
    @GetMapping("/items/search")
    public List<Map<String, Object>> search(@RequestParam String q) {
        return jdbc.queryForList("""
                SELECT id, code, name FROM item WHERE name ILIKE ? ORDER BY id LIMIT 50""", "%" + q + "%");
    }
}
