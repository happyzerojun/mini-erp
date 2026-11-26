package kr.mini.erp.accounting;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "accounting_period", uniqueConstraints = @UniqueConstraint(columnNames = "ym"))
public class AccountingPeriod {
    public enum Status { OPEN, CLOSED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 7)
    private String ym;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 6)
    private Status status;
    private Instant closedAt;
    private String closedBy;

    protected AccountingPeriod() {}

    public AccountingPeriod(String ym) { this.ym = ym; this.status = Status.OPEN; }

    public void close(String by) { this.status = Status.CLOSED; this.closedAt = Instant.now(); this.closedBy = by; }

    public String getYm() { return ym; }
    public Status getStatus() { return status; }
    public Instant getClosedAt() { return closedAt; }
    public String getClosedBy() { return closedBy; }
}
