package kr.mini.msa.common;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    List<OutboxEvent> findByPublishedAtIsNullOrderByIdAsc(Pageable page);

    @Modifying
    @Query("update OutboxEvent e set e.publishedAt = :now where e.id in :ids")
    int markPublished(@Param("ids") Collection<Long> ids, @Param("now") Instant now);

    @Modifying
    @Query("update OutboxEvent e set e.attempts = e.attempts + 1 where e.id = :id")
    int bumpAttempts(@Param("id") Long id);

    long countByPublishedAtIsNull();
}
