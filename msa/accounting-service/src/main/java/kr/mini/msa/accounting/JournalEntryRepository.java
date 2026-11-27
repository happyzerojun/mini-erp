package kr.mini.msa.accounting;

import org.springframework.data.jpa.repository.JpaRepository;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {
    boolean existsByDocNo(String docNo);
}
