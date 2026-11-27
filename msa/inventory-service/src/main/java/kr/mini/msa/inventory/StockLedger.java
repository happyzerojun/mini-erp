package kr.mini.msa.inventory;

import jakarta.persistence.*;
import java.time.Instant;

/** 수불 이력. 보상(COMPENSATION)도 지우지 않고 반대 방향 행으로 남긴다. */
@Entity
@Table(name = "stock_ledger", indexes = @Index(name = "ix_ledger_item", columnList = "item_id, id"))
public class StockLedger {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false)
    private Long itemId;
    @Column(name = "qty_change", nullable = false)
    private long qtyChange;
    @Column(name = "balance_after", nullable = false)
    private long balanceAfter;
    @Column(nullable = false, length = 20)
    private String reason;
    @Column(name = "doc_no", nullable = false, length = 60)
    private String docNo;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected StockLedger() {}
    public StockLedger(Long itemId, long qtyChange, long balanceAfter, String reason, String docNo) {
        this.itemId = itemId; this.qtyChange = qtyChange; this.balanceAfter = balanceAfter; this.reason = reason; this.docNo = docNo;
    }
    public Long getId() { return id; }
    public Long getItemId() { return itemId; }
    public long getQtyChange() { return qtyChange; }
    public long getBalanceAfter() { return balanceAfter; }
    public String getReason() { return reason; }
    public String getDocNo() { return docNo; }
}
