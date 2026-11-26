package kr.mini.erp.accounting;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kr.mini.erp.common.AppendOnlyListener;

@Entity
@EntityListeners(AppendOnlyListener.class)
@Table(name = "journal_entry", indexes = {
        @Index(name = "ix_je_period_date", columnList = "period_ym, entry_date"),
        @Index(name = "ix_je_source", columnList = "source_no")})
public class JournalEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;
    @Column(name = "period_ym", nullable = false, length = 7)
    private String periodYm;
    @Column(name = "source_type", nullable = false, length = 20)
    private String sourceType;
    @Column(name = "source_no", length = 50)
    private String sourceNo;
    /** 이 전표가 되돌리는 원전표 id. 정정은 수정이 아니라 역분개 전표로 한다. */
    @Column(name = "reverses_id", unique = true)
    private Long reversesId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "created_by", nullable = false, length = 50)
    private String createdBy;
    @OneToMany(mappedBy = "entry", cascade = CascadeType.ALL)
    private List<JournalLine> lines = new ArrayList<>();

    protected JournalEntry() {}

    public JournalEntry(LocalDate date, String sourceType, String sourceNo, Long reversesId, String by) {
        this.entryDate = date; this.periodYm = date.toString().substring(0, 7);
        this.sourceType = sourceType; this.sourceNo = sourceNo; this.reversesId = reversesId;
        this.createdAt = Instant.now(); this.createdBy = by;
    }

    void addLine(JournalLine l) { lines.add(l); }

    public Long getId() { return id; }
    public LocalDate getEntryDate() { return entryDate; }
    public String getPeriodYm() { return periodYm; }
    public String getSourceType() { return sourceType; }
    public String getSourceNo() { return sourceNo; }
    public Long getReversesId() { return reversesId; }
    public String getCreatedBy() { return createdBy; }
    public List<JournalLine> getLines() { return lines; }
}
