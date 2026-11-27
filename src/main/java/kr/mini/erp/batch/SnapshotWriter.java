package kr.mini.erp.batch;

import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * UPSERT: UPDATE를 배치로 보내고 영향 행이 0인 것만 INSERT한다.
 * DB별 MERGE 문법에 기대지 않으려고 이렇게 했다. 같은 청크를 다시 써도 결과가 같다(멱등).
 * 알려진 한계: 일부 드라이버는 배치 영향 행 수를 SUCCESS_NO_INFO(-2)로 돌려준다(H2·PostgreSQL은 실제 값).
 * 두 Job이 동시에 같은 키를 INSERT하면 UNIQUE 위반이 나므로 동시 실행은 CloseRunLock으로 따로 막는다.
 */
public class SnapshotWriter implements ItemWriter<SnapshotRow> {
    private final JdbcTemplate jdbc;

    public SnapshotWriter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public void write(Chunk<? extends SnapshotRow> chunk) {
        List<? extends SnapshotRow> items = chunk.getItems();
        int[] counts = jdbc.batchUpdate("update stock_snapshot set closing_qty = ? where ym = ? and item_id = ?",
                items, items.size(), (ps, r) -> {
                    ps.setLong(1, r.closingQty()); ps.setString(2, r.ym()); ps.setLong(3, r.itemId());
                })[0];
        List<SnapshotRow> missing = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) if (counts[i] == 0) missing.add(items.get(i));
        if (missing.isEmpty()) return;
        jdbc.batchUpdate("insert into stock_snapshot (ym, item_id, closing_qty, created_at) values (?, ?, ?, ?)",
                missing, missing.size(), (ps, r) -> {
                    ps.setString(1, r.ym()); ps.setLong(2, r.itemId()); ps.setLong(3, r.closingQty());
                    ps.setTimestamp(4, java.sql.Timestamp.from(java.time.Instant.now()));
                });
    }
}
