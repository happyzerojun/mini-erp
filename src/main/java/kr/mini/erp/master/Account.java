package kr.mini.erp.master;

import jakarta.persistence.*;

@Entity
@Table(name = "account", uniqueConstraints = @UniqueConstraint(columnNames = "code"))
public class Account {
    public enum Type { ASSET, LIABILITY, EQUITY, REVENUE, EXPENSE }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 10)
    private String code;
    @Column(nullable = false, length = 50)
    private String name;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    private Type type;

    protected Account() {}

    public Account(String code, String name, Type type) { this.code = code; this.name = name; this.type = type; }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public Type getType() { return type; }
}
