package kr.mini.msa.accounting;

import jakarta.persistence.*;

@Entity
@Table(name = "journal_line", indexes = @Index(name = "ix_line_entry", columnList = "entry_id"))
public class JournalLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "entry_id", nullable = false)
    private Long entryId;
    @Column(name = "account_code", nullable = false, length = 10)
    private String accountCode;
    @Column(nullable = false)
    private long debit;
    @Column(nullable = false)
    private long credit;

    protected JournalLine() {}
    public JournalLine(Long entryId, String accountCode, long debit, long credit) {
        this.entryId = entryId; this.accountCode = accountCode; this.debit = debit; this.credit = credit;
    }
    public String getAccountCode() { return accountCode; }
    public long getDebit() { return debit; }
    public long getCredit() { return credit; }
}
