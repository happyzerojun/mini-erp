package kr.mini.erp.stock;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import kr.mini.erp.common.ErpExceptions.ConflictException;
import kr.mini.erp.stock.InventoryTx.Result;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 트랜잭션 바깥의 진입점. 낙관적 락은 충돌하면 트랜잭션 전체가 롤백되므로
 * 재시도는 트랜잭션 밖(여기)에서 새 트랜잭션으로 해야 한다.
 */
@Service
public class InventoryService {
    public static final int MAX_RETRY = 30;

    private final InventoryTx tx;
    private final AtomicLong optimisticRetries = new AtomicLong();

    private final MeterRegistry meters;

    public InventoryService(InventoryTx tx, MeterRegistry meters) { this.tx = tx; this.meters = meters; }

    public Result receive(Long itemId, long qty, long unitCost, LocalDate date) {
        return tx.receive(itemId, qty, unitCost, date);
    }

    /** 출고 한 건의 소요 시간을 전략·결과별로 기록한다(erp_ship_seconds). 결과는 ok / conflict / error. */
    public Result ship(Long itemId, long qty, long unitPrice, LocalDate date, StockStrategy strategy) {
        Timer.Sample sample = Timer.start(meters);
        String result = "ok";
        try {
            return doShip(itemId, qty, unitPrice, date, strategy);
        } catch (ConflictException e) {
            result = "conflict"; throw e;
        } catch (RuntimeException e) {
            result = "error"; throw e;
        } finally {
            sample.stop(Timer.builder("erp.ship").tag("strategy", strategy.name()).tag("result", result).register(meters));
        }
    }

    private Result doShip(Long itemId, long qty, long unitPrice, LocalDate date, StockStrategy strategy) {
        if (strategy != StockStrategy.OPTIMISTIC) return tx.ship(itemId, qty, unitPrice, date, strategy);
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                return tx.ship(itemId, qty, unitPrice, date, strategy);
            } catch (ObjectOptimisticLockingFailureException e) {
                optimisticRetries.incrementAndGet();
                try { Thread.sleep(ThreadLocalRandom.current().nextInt(1, 8)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
        }
        throw new ConflictException("재고 변경 충돌이 계속되어 " + MAX_RETRY + "회 재시도 후 포기했습니다");
    }

    public long optimisticRetries() { return optimisticRetries.get(); }
    public void resetCounters() { optimisticRetries.set(0); }
}
