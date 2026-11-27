package kr.mini.erp.event;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedRepository extends JpaRepository<ProcessedEvent, String> {}
