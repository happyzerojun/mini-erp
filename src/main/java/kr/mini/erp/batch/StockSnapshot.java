package kr.mini.erp.batch;

import jakarta.persistence.*;

import java.time.Instant;

/** 월말 재고 스냅샷. (ym, item_id)당 한 행. 같은 마감을 다시 돌려도 행이 늘지 않도록 UNIQUE를 둔다. */
@Entity
@Table(name = "stock_snapshot", uniqueConstraints = @UniqueConstraint(name = "uq_snapshot_ym_item", columnNames = {"ym", "item_id"}))
public class StockSnapshot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 7)
    private String ym;
    @Column(name = "item_id", nullable = false)
    private Long itemId;
    @Column(name = "closing_qty", nullable = false)
    private long closingQty;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected StockSnapshot() {}
}
