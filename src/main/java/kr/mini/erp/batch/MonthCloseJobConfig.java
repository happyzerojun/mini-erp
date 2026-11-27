package kr.mini.erp.batch;

import kr.mini.erp.accounting.AccountingPeriod;
import kr.mini.erp.accounting.AccountingPeriodRepository;
import kr.mini.erp.accounting.PeriodService;
import kr.mini.erp.common.ActorContext;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.batch.item.database.JdbcCursorItemReader;
import org.springframework.batch.item.database.builder.JdbcCursorItemReaderBuilder;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * 월 마감 Job = 스냅샷(청크) → 검증(태스클릿) → 기간 마감(태스클릿).
 * 스냅샷이 틀렸는데 기간부터 닫으면 되돌릴 수 없으므로(마감 후 수정 차단) 기간 마감을 맨 뒤에 둔다.
 */
@Configuration
public class MonthCloseJobConfig {
    public static final String JOB = "monthCloseJob";

    @Bean
    Job monthCloseJob(JobRepository repo, Step snapshotStep, Step verifyStep, Step closePeriodStep) {
        return new JobBuilder(JOB, repo).start(snapshotStep).next(verifyStep).next(closePeriodStep).build();
    }

    @Bean
    @StepScope
    JdbcCursorItemReader<SnapshotRow> snapshotReader(DataSource ds,
            @Value("#{jobParameters['ym']}") String ym, @Value("#{jobParameters['mode']}") String mode) {
        String end = endOf(ym).toString();
        boolean aggregate = !"PER_ITEM".equals(mode);
        // AGGREGATE: 원장을 한 번 훑어 품목별 합계. PER_ITEM: 품목 목록만 읽고 합계는 processor가 품목마다 조회.
        String sql = aggregate
                ? "select s.item_id, coalesce(sum(l.change_qty), 0) as q from stock s "
                  + "left join stock_ledger l on l.item_id = s.item_id and l.move_date <= ? group by s.item_id order by s.item_id"
                : "select s.item_id, 0 as q from stock s order by s.item_id";
        return new JdbcCursorItemReaderBuilder<SnapshotRow>().name("snapshotReader").dataSource(ds).sql(sql)
                .preparedStatementSetter(ps -> { if (aggregate) ps.setObject(1, LocalDate.parse(end)); })
                .rowMapper((rs, i) -> new SnapshotRow(ym, rs.getLong(1), rs.getLong(2)))
                .fetchSize(1000).build();
    }

    @Bean
    @StepScope
    ItemProcessor<SnapshotRow, SnapshotRow> snapshotProcessor(JdbcTemplate jdbc, FaultInjector fault,
            @Value("#{jobParameters['ym']}") String ym, @Value("#{jobParameters['mode']}") String mode) {
        LocalDate end = endOf(ym);
        return row -> {
            fault.check(row.itemId());
            long q = row.closingQty();
            if ("PER_ITEM".equals(mode)) {
                q = jdbc.queryForObject("select coalesce(sum(change_qty), 0) from stock_ledger where item_id = ? and move_date <= ?",
                        Long.class, row.itemId(), end);
            }
            // 원장 합이 음수면 데이터가 깨진 것이다. 스킵하고 검증 단계에서 건수 차이로 걸러 낸다.
            if (q < 0) throw new IllegalArgumentException("원장 합 음수: item " + row.itemId() + " qty " + q);
            return new SnapshotRow(row.ym(), row.itemId(), q);
        };
    }

    /** 청크 크기를 Job 파라미터로 받기 위한 step 스코프 완료 정책. Step 빈 자체는 싱글톤이어야 Job 조립 시점에 만들어진다. */
    @Bean
    @StepScope
    org.springframework.batch.repeat.policy.SimpleCompletionPolicy chunkPolicy(@Value("#{jobParameters['chunk']}") Long chunk) {
        return new org.springframework.batch.repeat.policy.SimpleCompletionPolicy(chunk == null ? 1000 : chunk.intValue());
    }

    @Bean
    Step snapshotStep(JobRepository repo, PlatformTransactionManager tx, JdbcCursorItemReader<SnapshotRow> snapshotReader,
                      ItemProcessor<SnapshotRow, SnapshotRow> snapshotProcessor, JdbcTemplate jdbc,
                      org.springframework.batch.repeat.policy.SimpleCompletionPolicy chunkPolicy) {
        return new StepBuilder("snapshotStep", repo)
                .<SnapshotRow, SnapshotRow>chunk(chunkPolicy, tx)
                .reader(snapshotReader).processor(snapshotProcessor).writer(new SnapshotWriter(jdbc))
                .faultTolerant()
                .skip(IllegalArgumentException.class).skipLimit(100)
                .retry(TransientDataAccessException.class).retryLimit(3)
                .build();
    }

    @Bean
    Step verifyStep(JobRepository repo, PlatformTransactionManager tx, JdbcTemplate jdbc) {
        Tasklet t = (c, ctx) -> {
            String ym = ctx.getStepContext().getJobParameters().get("ym").toString();
            LocalDate end = endOf(ym);
            long snap = jdbc.queryForObject("select coalesce(sum(closing_qty),0) from stock_snapshot where ym = ?", Long.class, ym);
            long ledger = jdbc.queryForObject("select coalesce(sum(change_qty),0) from stock_ledger where move_date <= ?", Long.class, end);
            long snapRows = jdbc.queryForObject("select count(*) from stock_snapshot where ym = ?", Long.class, ym);
            long stockRows = jdbc.queryForObject("select count(*) from stock", Long.class);
            if (snapRows != stockRows) throw new IllegalStateException("스냅샷 행 수 " + snapRows + " != 품목 수 " + stockRows);
            if (snap != ledger) throw new IllegalStateException("스냅샷 합 " + snap + " != 원장 합 " + ledger);
            return RepeatStatus.FINISHED;
        };
        return new StepBuilder("verifyStep", repo).tasklet(t, tx).build();
    }

    @Bean
    Step closePeriodStep(JobRepository repo, PlatformTransactionManager tx, PeriodService periods, AccountingPeriodRepository periodRepo) {
        Tasklet t = (c, ctx) -> {
            String ym = ctx.getStepContext().getJobParameters().get("ym").toString();
            ActorContext.set("batch");
            boolean closed = periodRepo.findByYm(ym).map(p -> p.getStatus() == AccountingPeriod.Status.CLOSED).orElse(false);
            if (!closed) periods.close(ym); // 이미 닫혀 있으면 건너뛴다: 재시작·재실행해도 같은 결과
            return RepeatStatus.FINISHED;
        };
        return new StepBuilder("closePeriodStep", repo).tasklet(t, tx).build();
    }

    static LocalDate endOf(String ym) { return YearMonth.parse(ym).atEndOfMonth(); }
}
