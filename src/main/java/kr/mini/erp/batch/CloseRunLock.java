package kr.mini.erp.batch;

import jakarta.persistence.*;

import java.time.Instant;

/** 같은 월의 마감 Job이 둘 이상 동시에 도는 것을 막는 행 잠금. PK 충돌이 곧 "이미 실행 중"이다. */
@Entity
@Table(name = "close_run_lock")
public class CloseRunLock {
    @Id @Column(length = 7)
    private String ym;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    protected CloseRunLock() {}
}
