package kr.mini.msa.inventory;

import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, Long> {
    /** 조건부 UPDATE: 재고가 충분할 때만 차감한다. 0이면 부족. */
    @Modifying(clearAutomatically = true)
    @Query("update Stock s set s.qty = s.qty - :q where s.itemId = :id and s.qty >= :q")
    int decreaseIfEnough(@Param("id") Long id, @Param("q") long q);

    @Modifying(clearAutomatically = true)
    @Query("update Stock s set s.qty = s.qty + :q where s.itemId = :id")
    int increase(@Param("id") Long id, @Param("q") long q);

    @Query("select s.qty from Stock s where s.itemId = :id")
    Optional<Long> findQty(@Param("id") Long id);
}
