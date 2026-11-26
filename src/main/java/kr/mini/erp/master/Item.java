package kr.mini.erp.master;

import jakarta.persistence.*;

@Entity
@Table(name = "item", uniqueConstraints = @UniqueConstraint(columnNames = "code"))
public class Item {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 30)
    private String code;
    @Column(nullable = false, length = 100)
    private String name;
    /** 표준원가(원). 출고 시 매출원가 전표에 쓴다. 이동평균·선입선출은 구현하지 않았다. */
    @Column(nullable = false)
    private long standardCost;

    protected Item() {}

    public Item(String code, String name, long standardCost) {
        this.code = code; this.name = name; this.standardCost = standardCost;
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public long getStandardCost() { return standardCost; }
}
