package kr.mini.msa.inventory;

import jakarta.persistence.*;

@Entity
@Table(name = "stock")
public class Stock {
    @Id @Column(name = "item_id")
    private Long itemId;
    @Column(nullable = false)
    private long qty;

    protected Stock() {}
    public Stock(Long itemId, long qty) { this.itemId = itemId; this.qty = qty; }
    public Long getItemId() { return itemId; }
    public long getQty() { return qty; }
}
