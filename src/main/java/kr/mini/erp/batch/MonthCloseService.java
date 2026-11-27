package kr.mini.erp.batch;

import kr.mini.erp.common.ErpExceptions.ConflictException;
import org.springframework.batch.core.*;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;

@Service
public class MonthCloseService {
    /** 락이 이보다 오래되면 죽은 실행의 잔재로 보고 지운다. */
    static final long STALE_SECONDS = 1800;

    public record Outcome(String status, long readCount, long writeCount, long skipCount, long millis, Long executionId) {}

    private final JobLauncher launcher;
    private final Job job;
    private final JdbcTemplate jdbc;

    public MonthCloseService(JobLauncher launcher, Job monthCloseJob, JdbcTemplate jdbc) {
        this.launcher = launcher; this.job = monthCloseJob; this.jdbc = jdbc;
    }

    public Outcome run(String ym, String mode, int chunk, int attempt) {
        YearMonth.parse(ym);
        acquire(ym);
        try {
            JobParameters p = new JobParametersBuilder()
                    .addString("ym", ym).addLong("attempt", (long) attempt)          // 식별 파라미터: 같은 값이면 같은 JobInstance
                    .addString("mode", mode, false).addLong("chunk", (long) chunk, false) // 비식별: 바꿔도 같은 인스턴스
                    .toJobParameters();
            JobExecution e = launcher.run(job, p);
            StepExecution s = e.getStepExecutions().stream().filter(x -> x.getStepName().equals("snapshotStep")).findFirst().orElse(null);
            long millis = e.getEndTime() == null || e.getStartTime() == null ? 0
                    : java.time.Duration.between(e.getStartTime(), e.getEndTime()).toMillis();
            return new Outcome(e.getStatus().name(), s == null ? 0 : s.getReadCount(), s == null ? 0 : s.getWriteCount(),
                    s == null ? 0 : s.getSkipCount(), millis, e.getId());
        } catch (JobInstanceAlreadyCompleteException | JobExecutionAlreadyRunningException ex) {
            throw new ConflictException("이미 처리된 마감 실행입니다: " + ym + " attempt=" + attempt + " (" + ex.getClass().getSimpleName() + ")");
        } catch (JobExecutionException ex) {
            throw new IllegalStateException(ex);
        } finally {
            release(ym);
        }
    }

    private void acquire(String ym) {
        jdbc.update("delete from close_run_lock where ym = ? and started_at < ?", ym, Timestamp.from(Instant.now().minusSeconds(STALE_SECONDS)));
        try {
            jdbc.update("insert into close_run_lock (ym, started_at) values (?, ?)", ym, Timestamp.from(Instant.now()));
        } catch (DuplicateKeyException ex) {
            throw new ConflictException("같은 월의 마감이 이미 실행 중입니다: " + ym);
        }
    }

    private void release(String ym) { jdbc.update("delete from close_run_lock where ym = ?", ym); }
}
