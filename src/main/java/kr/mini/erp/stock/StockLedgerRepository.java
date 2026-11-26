package kr.mini.erp.stock;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockLedgerRepository extends JpaRepository<StockLedger, Long> {
    List<StockLedger> findByItemIdOrderByIdAsc(Long itemId);

    @Query("select coalesce(sum(l.changeQty), 0) from StockLedger l where l.itemId = :itemId")
    long sumChange(@Param("itemId") Long itemId);
}
