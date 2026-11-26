package kr.mini.erp.accounting;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {
    Optional<JournalEntry> findByReversesId(Long reversesId);

    List<JournalEntry> findBySourceNo(String sourceNo);

    @Query("select l.account.code, sum(l.debit), sum(l.credit) from JournalLine l group by l.account.code order by l.account.code")
    List<Object[]> trialBalanceRows();
}
