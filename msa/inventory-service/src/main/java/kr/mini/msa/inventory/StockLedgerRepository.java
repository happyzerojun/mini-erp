package kr.mini.msa.inventory;

import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface StockLedgerRepository extends JpaRepository<StockLedger, Long> {
    List<StockLedger> findByItemIdOrderByIdAsc(Long itemId);

    @Query("select coalesce(sum(l.qtyChange), 0) from StockLedger l where l.itemId = :id")
    long sumChange(@Param("id") Long id);
}
