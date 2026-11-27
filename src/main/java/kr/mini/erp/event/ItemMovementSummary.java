package kr.mini.erp.event;

import jakarta.persistence.*;
import java.time.Instant;

/** 이벤트로 만든 읽기 모델: 품목별 누적 입고·출고 수량. 원장(stock_ledger)과 다른 경로로 같은 숫자를 만든다. */
@Entity
@Table(name = "item_movement_summary")
public class ItemMovementSummary {
    @Id @Column(name = "item_id")
    private Long itemId;
    @Column(name = "received_qty", nullable = false)
    private long receivedQty;
    @Column(name = "shipped_qty", nullable = false)
    private long shippedQty;
    @Column(name = "event_count", nullable = false)
    private long eventCount;
    @Column(name = "last_balance", nullable = false)
    private long lastBalance;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ItemMovementSummary() {}

    public ItemMovementSummary(Long itemId) { this.itemId = itemId; this.updatedAt = Instant.now(); }

    public void apply(StockMoved e) {
        if ("RECEIPT".equals(e.type())) receivedQty += e.qty(); else shippedQty += e.qty();
        eventCount++;
        lastBalance = e.balanceAfter();
        updatedAt = Instant.now();
    }

    public Long getItemId() { return itemId; }
    public long getReceivedQty() { return receivedQty; }
    public long getShippedQty() { return shippedQty; }
    public long getEventCount() { return eventCount; }
    public long getLastBalance() { return lastBalance; }
}
