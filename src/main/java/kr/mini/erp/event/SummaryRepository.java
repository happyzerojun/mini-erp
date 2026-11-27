package kr.mini.erp.event;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SummaryRepository extends JpaRepository<ItemMovementSummary, Long> {}
