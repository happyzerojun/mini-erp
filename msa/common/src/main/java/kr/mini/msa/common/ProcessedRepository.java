package kr.mini.msa.common;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedRepository extends JpaRepository<ProcessedEvent, String> {}
