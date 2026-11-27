package kr.mini.erp.stock;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, Long> {
    Optional<Stock> findByItemId(Long itemId);

    /** 방식 1. 조건부 UPDATE: 읽기와 검사와 쓰기를 한 문장으로 끝낸다. 영향 행이 0이면 부족. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update versioned Stock s set s.qty = s.qty - :n where s.itemId = :itemId and s.qty >= :n")
    int decreaseIfEnough(@Param("itemId") Long itemId, @Param("n") long n);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update versioned Stock s set s.qty = s.qty + :n where s.itemId = :itemId")
    int increase(@Param("itemId") Long itemId, @Param("n") long n);

    @Query("select s.qty from Stock s where s.itemId = :itemId")
    Optional<Long> findQty(@Param("itemId") Long itemId);

    /** 방식 3. 비관적 락: SELECT ... FOR UPDATE. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.itemId = :itemId")
    Optional<Stock> findForUpdate(@Param("itemId") Long itemId);

    /** Oracle 비교용. lock.timeout=0 이면 Hibernate가 FOR UPDATE NOWAIT 를 붙인다(대기하지 않고 바로 실패). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select s from Stock s where s.itemId = :itemId")
    Optional<Stock> findForUpdateNoWait(@Param("itemId") Long itemId);
}
