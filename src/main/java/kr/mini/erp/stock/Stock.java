package kr.mini.erp.stock;

import jakarta.persistence.*;
import kr.mini.erp.common.ErpExceptions.InsufficientStockException;
import org.hibernate.annotations.Check;

@Entity
@Check(constraints = "qty >= 0")
@Table(name = "stock", uniqueConstraints = @UniqueConstraint(columnNames = "item_id"))
public class Stock {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false)
    private Long itemId;
    @Column(nullable = false)
    private long qty;
    @Version
    private long version;

    protected Stock() {}

    public Stock(Long itemId) { this.itemId = itemId; }

    public void decrease(long n) {
        if (qty < n) throw new InsufficientStockException(itemId, qty, n);
        qty -= n;
    }

    public Long getItemId() { return itemId; }
    public long getQty() { return qty; }
    public long getVersion() { return version; }
}
