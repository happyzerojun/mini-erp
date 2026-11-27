package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/**
 * 실제 Kafka(Docker, KRaft 1대) + PostgreSQL 16에 붙여 재는 실험. 평소 mvn test에서는 건너뛴다.
 * 실행: README의 "Kafka 이벤트 실험" 절 참고. 결과는 results/kafka-experiments.md에 쓴다.
 */
@EnabledIfEnvironmentVariable(named = "ERP_EXPERIMENT", matches = "1")
@SpringBootTest(properties = {"erp.kafka.enabled=true", "spring.jpa.hibernate.ddl-auto=create"})
class KafkaExperimentTest extends ErpTestBase {
    @Autowired KafkaListenerEndpointRegistry registry;
    @Autowired MeterRegistry meters;

    final StringBuilder report = new StringBuilder();

    // ---------- 도구 ----------
    long pending() { return jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Long.class); }

    /** processed_event가 n건이 될 때까지 걸린 ms. 시간 안에 못 오면 -1 */
    long awaitProcessed(long n, long timeoutMs) throws InterruptedException {
        long t0 = System.nanoTime();
        while ((System.nanoTime() - t0) / 1_000_000 < timeoutMs) {
            if (count("processed_event") >= n) return (System.nanoTime() - t0) / 1_000_000;
            Thread.sleep(20);
        }
        return -1;
    }

    static long pct(List<Long> sorted, double p) { return sorted.get((int) Math.min(sorted.size() - 1, Math.ceil(p * sorted.size()) - 1)); }

    void docker(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of("docker")); cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).inheritIO().start();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    }

    List<Item> seedItems(int n) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < n; i++) items.add(itemWithStock("X-" + System.nanoTime() + "-" + i, 100, 1_000_000));
        return items;
    }

    /** threads개가 ops건을 나눠서 출고(1개씩). 반환: 걸린 ms */
    long load(List<Item> items, int ops, int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger next = new AtomicInteger();
        long t0 = System.nanoTime();
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < threads; t++) fs.add(pool.submit(() -> {
            int i;
            while ((i = next.getAndIncrement()) < ops) {
                inventory.ship(items.get(i % items.size()).getId(), 1, 150, NOV, StockStrategy.CONDITIONAL);
            }
        }));
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        return (System.nanoTime() - t0) / 1_000_000;
    }

    /** 읽기 모델과 원장이 같은 숫자인지: 품목마다 입고합-출고합 == 현재고, 이벤트 수 == outbox 수 */
    void assertConsistent(List<Item> items) {
        for (Item it : items) {
            Map<String, Object> s = jdbc.queryForMap("select received_qty, shipped_qty, last_balance from item_movement_summary where item_id = ?", it.getId());
            long r = ((Number) s.get("received_qty")).longValue(), sh = ((Number) s.get("shipped_qty")).longValue();
            assertThat(r - sh).as("품목 %d 읽기 모델 입고-출고", it.getId()).isEqualTo(qty(it.getId()));
            assertThat(((Number) s.get("last_balance")).longValue()).as("품목 %d 마지막 잔량", it.getId()).isEqualTo(qty(it.getId()));
        }
        assertThat(count("processed_event")).as("처리된 이벤트 수 == 발행된 outbox 수").isEqualTo(count("outbox_event"));
        assertThat(pending()).isZero();
    }

    @Test
    void 실험() throws Exception {
        report.append("# Kafka 이벤트 실험 결과\n\n");
        report.append("측정 조건: ").append(System.getProperty("erp.env", "MacBook Air M2 16GB")).append(", JDK ")
                .append(System.getProperty("java.version")).append(", 앱은 호스트(mvn test), Kafka apache/kafka:3.9.0 단일 브로커(KRaft, 파티션 3), PostgreSQL 16. ")
                .append("릴레이 폴링 100ms·배치 200, 소비자 1개(스레드 1), 컨테이너 메모리 한도 각 1GB. 값은 이 조건에서 한 번 잰 결과다.\n\n");

        // ---- 실험 1: 정상 부하에서 처리량과 이벤트 지연
        List<Item> items = seedItems(20);
        assertThat(awaitProcessed(20, 30_000)).isGreaterThanOrEqualTo(0);
        // 워밍업: Hibernate 벌크 UPDATE 쿼리는 첫 실행을 여러 스레드가 동시에 하면 ConcurrentModificationException이 난 적이 있어 한 번씩 순차 실행한다
        for (int i = 0; i < 20; i++) inventory.ship(items.get(i % items.size()).getId(), 1, 150, NOV, StockStrategy.CONDITIONAL);
        assertThat(awaitProcessed(40, 30_000)).isGreaterThanOrEqualTo(0);
        long base = count("processed_event");
        int ops = 3000, threads = 16;
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicLong peak = new AtomicLong();
        Thread sampler = new Thread(() -> {
            while (sampling.get()) { peak.accumulateAndGet(pending(), Math::max); try { Thread.sleep(50); } catch (InterruptedException e) { return; } }
        });
        sampler.start();
        long loadMs = load(items, ops, threads);
        long drainMs = awaitProcessed(base + ops, 60_000);
        sampling.set(false); sampler.join();
        assertThat(drainMs).as("부하 종료 후 소비 완료").isGreaterThanOrEqualTo(0);
        List<Long> lat = new ArrayList<>(jdbc.queryForList("select latency_ms from processed_event order by processed_at desc limit " + ops, Long.class));
        Collections.sort(lat);
        assertConsistent(items);
        report.append("## 1. 정상 부하: 출고 ").append(ops).append("건, 스레드 ").append(threads).append("\n\n")
                .append("| 지표 | 값 |\n|---|---|\n")
                .append("| 업무 처리량(출고 트랜잭션 + outbox INSERT) | ").append(ops * 1000L / loadMs).append(" 건/초 (").append(loadMs).append(" ms) |\n")
                .append("| 부하 종료 후 소비 완료까지 | ").append(drainMs).append(" ms |\n")
                .append("| 이벤트 지연 p50 / p95 / p99 / max (업무 확정부터 소비 완료) | ").append(pct(lat, .5)).append(" / ").append(pct(lat, .95)).append(" / ")
                .append(pct(lat, .99)).append(" / ").append(lat.get(lat.size() - 1)).append(" ms |\n")
                .append("| outbox 미발행 최대 적체 | ").append(peak.get()).append(" 건 |\n")
                .append("| 정합성(품목별 입고-출고 == 현재고, 처리 건수 == outbox 건수) | 일치 |\n\n");

        // ---- 실험 2: 브로커 중단 중에도 업무는 성공하고 복구 후 전부 소비된다
        long before = count("outbox_event");
        docker("stop", "erp-kafka");
        int down = 500;
        long downMs = load(items, down, 8);
        long pendingDown = pending();
        long failedBusiness = 0; // load()는 예외가 나면 get()에서 터진다 = 여기까지 왔으면 업무 실패 0
        long t0 = System.nanoTime();
        docker("start", "erp-kafka");
        long recoverMs = awaitProcessed(before + down, 120_000);
        long recoverFromStart = (System.nanoTime() - t0) / 1_000_000;
        assertThat(recoverMs).as("브로커 복구 후 소비 완료").isGreaterThanOrEqualTo(0);
        assertConsistent(items);
        report.append("## 2. 브로커 중단: 브로커를 멈추고 출고 ").append(down).append("건\n\n")
                .append("| 지표 | 값 |\n|---|---|\n")
                .append("| 브로커 중단 중 업무 트랜잭션 실패 | ").append(failedBusiness).append("건 (").append(down).append("건 모두 성공, ").append(downMs).append(" ms) |\n")
                .append("| 중단 중 outbox 적체 | ").append(pendingDown).append("건 |\n")
                .append("| 브로커 start 후 전부 소비될 때까지 | ").append(recoverFromStart).append(" ms |\n")
                .append("| 정합성 | 일치 |\n\n");

        // ---- 실험 3: 부하 한가운데 브로커를 재시작(중복 발행 유도)
        long dupBefore = (long) meters.counter("erp.event.duplicates").count();
        long before3 = count("outbox_event");
        int ops3 = 9000;
        Thread chaos = new Thread(() -> {
            try { Thread.sleep(1500); docker("restart", "erp-kafka"); } catch (Exception e) { throw new RuntimeException(e); }
        });
        chaos.start();
        long ms3 = load(items, ops3, 6);
        chaos.join();
        long drain3 = awaitProcessed(before3 + ops3, 120_000);
        assertThat(drain3).isGreaterThanOrEqualTo(0);
        assertConsistent(items);
        long dups = (long) meters.counter("erp.event.duplicates").count() - dupBefore;
        report.append("## 3. 부하 도중 브로커 재시작: 출고 ").append(ops3).append("건\n\n")
                .append("| 지표 | 값 |\n|---|---|\n")
                .append("| 업무 처리 | ").append(ops3).append("건 모두 성공 (").append(ms3).append(" ms) |\n")
                .append("| 소비자가 걸러낸 중복 이벤트 | ").append(dups).append("건 |\n")
                .append("| 최종 읽기 모델 | 입고-출고 == 현재고, 처리 건수 == outbox 건수 |\n\n");

        // ---- 실험 4: 소비자만 멈췄다 켜기(랙 누적과 따라잡기)
        registry.getListenerContainers().forEach(c -> c.stop());
        long before4 = count("processed_event");
        int ops4 = 2000;
        long ms4 = load(items, ops4, 16);
        long relayed = 0; long w0 = System.nanoTime();
        while (pending() > 0 && (System.nanoTime() - w0) / 1_000_000 < 60_000) Thread.sleep(50);
        assertThat(count("processed_event")).as("소비자가 멈춰 있는 동안은 늘지 않는다").isEqualTo(before4);
        long t4 = System.nanoTime();
        registry.getListenerContainers().forEach(c -> c.start());
        long catchUp = awaitProcessed(before4 + ops4, 60_000);
        assertThat(catchUp).isGreaterThanOrEqualTo(0);
        assertConsistent(items);
        report.append("## 4. 소비자 중단: 소비자를 멈추고 출고 ").append(ops4).append("건 뒤 재개\n\n")
                .append("| 지표 | 값 |\n|---|---|\n")
                .append("| 업무 처리(소비자가 멈춘 상태) | ").append(ops4).append("건 성공 (").append(ms4).append(" ms), 토픽에 쌓인 뒤 outbox는 비워짐 |\n")
                .append("| 소비자 재개 후 따라잡기 | ").append(catchUp).append(" ms |\n")
                .append("| 정합성 | 일치 |\n");

        Path out = Path.of("results/kafka-experiments.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString());
        System.out.println(report);
    }
}
