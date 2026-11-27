package kr.mini.msa.accounting;

import jakarta.persistence.*;

@Entity
@Table(name = "accounting_period")
public class AccountingPeriod {
    @Id @Column(length = 7)
    private String ym;
    @Column(nullable = false)
    private boolean closed;

    protected AccountingPeriod() {}
    public AccountingPeriod(String ym, boolean closed) { this.ym = ym; this.closed = closed; }
    public String getYm() { return ym; }
    public boolean isClosed() { return closed; }
    public void close() { this.closed = true; }
}
