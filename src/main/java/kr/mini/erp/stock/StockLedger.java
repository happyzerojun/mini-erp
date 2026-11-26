package kr.mini.erp.stock;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import kr.mini.erp.common.AppendOnlyListener;

/** 수불 이력. 현재고는 이 이력의 합과 같아야 한다. 수정·삭제 불가. */
@Entity
@EntityListeners(AppendOnlyListener.class)
@Table(name = "stock_ledger", indexes = @Index(name = "ix_ledger_item_id", columnList = "item_id, id"))
public class StockLedger {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false)
    private Long itemId;
    @Column(name = "change_qty", nullable = false)
    private long changeQty;
    @Column(name = "balance_after", nullable = false)
    private long balanceAfter;
    @Column(name = "ref_type", nullable = false, length = 10)
    private String refType;
    @Column(name = "ref_no", nullable = false, length = 50)
    private String refNo;
    @Column(name = "move_date", nullable = false)
    private LocalDate moveDate;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "created_by", nullable = false, length = 50)
    private String createdBy;

    protected StockLedger() {}

    public StockLedger(Long itemId, long changeQty, long balanceAfter, String refType, String refNo, LocalDate moveDate, String by) {
        this.itemId = itemId; this.changeQty = changeQty; this.balanceAfter = balanceAfter;
        this.refType = refType; this.refNo = refNo; this.moveDate = moveDate; this.createdBy = by;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getItemId() { return itemId; }
    public long getChangeQty() { return changeQty; }
    public long getBalanceAfter() { return balanceAfter; }
    public String getRefType() { return refType; }
    public String getRefNo() { return refNo; }
    public LocalDate getMoveDate() { return moveDate; }
    public String getCreatedBy() { return createdBy; }
}
