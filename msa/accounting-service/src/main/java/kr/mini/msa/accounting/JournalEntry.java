package kr.mini.msa.accounting;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "journal_entry", indexes = @Index(name = "ix_entry_date", columnList = "entry_date"))
public class JournalEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    /** 재고 서비스의 문서번호. UNIQUE라서 같은 출고로 전표가 두 번 생기지 않는다. */
    @Column(name = "doc_no", nullable = false, unique = true, length = 60)
    private String docNo;
    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;
    @Column(nullable = false, length = 20)
    private String type;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected JournalEntry() {}
    public JournalEntry(String docNo, LocalDate entryDate, String type) { this.docNo = docNo; this.entryDate = entryDate; this.type = type; }
    public Long getId() { return id; }
    public String getDocNo() { return docNo; }
}
