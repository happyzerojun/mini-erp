package kr.mini.erp.accounting;

import jakarta.persistence.*;
import kr.mini.erp.common.AppendOnlyListener;
import kr.mini.erp.master.Account;
import org.hibernate.annotations.Check;

@Entity
@EntityListeners(AppendOnlyListener.class)
@Check(constraints = "debit >= 0 AND credit >= 0 AND (debit = 0 OR credit = 0) AND (debit + credit) > 0")
@Table(name = "journal_line", indexes = {
        @Index(name = "ix_jl_account_entry", columnList = "account_id, entry_id"),
        @Index(name = "ix_jl_entry", columnList = "entry_id")})
public class JournalLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "entry_id")
    private JournalEntry entry;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id")
    private Account account;
    @Column(nullable = false)
    private long debit;
    @Column(nullable = false)
    private long credit;

    protected JournalLine() {}

    JournalLine(JournalEntry entry, Account account, long debit, long credit) {
        this.entry = entry; this.account = account; this.debit = debit; this.credit = credit;
    }

    public Long getId() { return id; }
    public Account getAccount() { return account; }
    public long getDebit() { return debit; }
    public long getCredit() { return credit; }
}
