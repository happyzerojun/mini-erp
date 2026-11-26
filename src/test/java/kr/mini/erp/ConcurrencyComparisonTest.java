package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import kr.mini.erp.common.ActorContext;
import kr.mini.erp.common.ErpExceptions.ConflictException;
import kr.mini.erp.common.ErpExceptions.InsufficientStockException;
import kr.mini.erp.master.Item;
import kr.mini.erp.stock.StockStrategy;
import org.junit.jupiter.api.Test;

/** 재고 차감 동시성 4방식 비교. 결과 표는 target/concurrency-report.md 에도 쓴다. */
class ConcurrencyComparisonTest extends ErpTestBase {
    record Outcome(String scenario, StockStrategy strategy, int requests, int success, int insufficient, int failedOther,
                   long finalQty, long expectedQty, long ledgerSum, long journals, long retries, long millis) {
        boolean consistent() { return finalQty == expectedQty && finalQty >= 0; }
    }

    private Outcome run(String scenario, StockStrategy strategy, long stock, int requests, int threads) throws Exception {
        clean();
        Item item = itemWithStock("C-" + strategy + "-" + scenario.charAt(0), 100, stock);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger(), insuf = new AtomicInteger(), other = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            fs.add(pool.submit(() -> {
                ActorContext.set("worker");
                try {
                    go.await();
                    inventory.ship(item.getId(), 1, 150, NOV, strategy);
                    ok.incrementAndGet();
                } catch (InsufficientStockException e) {
                    insuf.incrementAndGet();
                } catch (ConflictException e) {
                    other.incrementAndGet();
                } catch (Exception e) {
                    other.incrementAndGet();
                } finally {
                    ActorContext.clear();
                }
                return null;
            }));
        }
        long t0 = System.nanoTime();
        go.countDown();
        for (Future<?> f : fs) f.get(120, TimeUnit.SECONDS);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown();
        long ledgerSum = jdbc.queryForObject("select coalesce(sum(change_qty),0) from stock_ledger where item_id = ?", Long.class, item.getId());
        long journals = count("journal_entry");
        return new Outcome(scenario, strategy, requests, ok.get(), insuf.get(), other.get(),
                qty(item.getId()), stock - ok.get(), ledgerSum, journals, inventory.optimisticRetries(), ms);
    }

    @Test
    void compareFourStrategies() throws Exception {
        // 워밍업(JIT·커넥션 풀·H2 캐시). 결과는 버린다.
        for (StockStrategy s : StockStrategy.values()) run("W", s, 1000, 1000, 16);
        List<Outcome> all = new ArrayList<>();
        for (StockStrategy s : StockStrategy.values()) {
            all.add(run("A 품절 경합(재고 10, 요청 100, 스레드 32)", s, 10, 100, 32));
        }
        for (StockStrategy s : StockStrategy.values()) {
            all.add(run("B 처리량(재고 2000, 요청 2000, 스레드 16)", s, 2000, 2000, 16));
        }

        StringBuilder md = new StringBuilder("| 시나리오 | 방식 | 성공 | 재고부족 | 기타실패 | 최종재고 | 기대재고 | 정합 | 낙관적 재시도 | 소요(ms) |\n|---|---|---|---|---|---|---|---|---|---|\n");
        for (Outcome o : all) {
            md.append("| %s | %s | %d | %d | %d | %d | %d | %s | %d | %d |\n".formatted(o.scenario(), o.strategy(), o.success(),
                    o.insufficient(), o.failedOther(), o.finalQty(), o.expectedQty(), o.consistent() ? "O" : "X", o.retries(), o.millis()));
        }
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/concurrency-report-" + dbName() + ".md"), md.toString());
        System.out.println(md);

        for (Outcome o : all) {
            if (o.strategy() == StockStrategy.NAIVE) continue; // 실험군: 깨지는 것을 보는 용도
            assertThat(o.consistent()).as(o.scenario() + " " + o.strategy() + " 재고 정합").isTrue();
            assertThat(o.success() + o.insufficient() + o.failedOther()).isEqualTo(o.requests());
            assertThat(o.ledgerSum()).as("수불 합 = 재고 변화").isEqualTo(o.finalQty());
            assertThat(o.journals()).as("출고 전표 수 = 성공 수 + 최초 입고 1건").isEqualTo(o.success() + 1);
            if (o.strategy() != StockStrategy.OPTIMISTIC) {
                // 락 없이 정확히 가져가는 방식은 품절 경합에서 정확히 재고 수만큼만 성공해야 한다
                assertThat(o.failedOther()).isZero();
            }
        }
        for (Outcome o : all) {
            if (o.scenario().startsWith("A") && (o.strategy() == StockStrategy.CONDITIONAL || o.strategy() == StockStrategy.PESSIMISTIC)) {
                assertThat(o.success()).isEqualTo(10);
                assertThat(o.finalQty()).isZero();
            }
        }
    }
}
