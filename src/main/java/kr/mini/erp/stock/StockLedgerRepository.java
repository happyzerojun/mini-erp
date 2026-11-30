package kr.mini.erp.stock;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockLedgerRepository extends JpaRepository<StockLedger, Long> {
    List<StockLedger> findByItemIdOrderByIdAsc(Long itemId);

    @Query("select coalesce(sum(l.changeQty), 0) from StockLedger l where l.itemId = :itemId")
    long sumChange(@Param("itemId") Long itemId);

    /** 가장 최근 수불의 잔고. 잔고는 누적 합이라 O(log n) 으로 현재 누적 값을 얻는다. */
    java.util.Optional<StockLedger> findFirstByItemIdOrderByIdDesc(Long itemId);

    /** 이 ID 다음부터 limit 건(keyset 페이징). */
    java.util.List<StockLedger> findByItemIdAndIdGreaterThanOrderByIdAsc(Long itemId, Long afterId, org.springframework.data.domain.Pageable page);
}
