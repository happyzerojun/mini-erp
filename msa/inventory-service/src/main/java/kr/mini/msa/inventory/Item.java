package kr.mini.msa.inventory;

import jakarta.persistence.*;

@Entity
@Table(name = "item")
public class Item {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 40)
    private String code;
    @Column(name = "standard_cost", nullable = false)
    private long standardCost;

    protected Item() {}
    public Item(String code, long standardCost) { this.code = code; this.standardCost = standardCost; }
    public Long getId() { return id; }
    public String getCode() { return code; }
    public long getStandardCost() { return standardCost; }
}
