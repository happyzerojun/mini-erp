package kr.mini.msa.accounting;

import java.util.List;
import org.springframework.data.jpa.repository.*;

public interface JournalLineRepository extends JpaRepository<JournalLine, Long> {
    @Query("select l.accountCode as code, sum(l.debit) as debit, sum(l.credit) as credit from JournalLine l group by l.accountCode order by l.accountCode")
    List<TrialRow> trialBalance();

    interface TrialRow { String getCode(); Long getDebit(); Long getCredit(); }
}
