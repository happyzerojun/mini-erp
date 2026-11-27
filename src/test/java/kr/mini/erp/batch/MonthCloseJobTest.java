package kr.mini.erp.batch;

import kr.mini.erp.common.ErpExceptions.ConflictException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonthCloseJobTest extends BatchTestBase {

    @Test
    void 스냅샷은_11월말까지만_집계하고_기간을_닫는다() {
        seed(50, 3); // 품목당 11월 30, 12월 5
        var o = service.run("2026-11", "AGGREGATE", 10, 0);
        assertThat(o.status()).isEqualTo("COMPLETED");
        assertThat(snapRows()).isEqualTo(50);
        assertThat(snapSum()).isEqualTo(50 * 30);
        assertThat(jdbc.queryForObject("select status from accounting_period where ym = '2026-11'", String.class)).isEqualTo("CLOSED");
    }

    @Test
    void 두_방식은_같은_결과를_낸다() {
        seed(30, 4);
        service.run("2026-11", "AGGREGATE", 7, 0);
        long a = snapSum();
        jdbc.update("delete from stock_snapshot");
        jdbc.update("delete from accounting_period");
        service.run("2026-11", "PER_ITEM", 7, 1);
        assertThat(snapSum()).isEqualTo(a);
        assertThat(snapRows()).isEqualTo(30);
    }

    @Test
    void 완료된_실행을_같은_파라미터로_다시_보내면_409() {
        seed(5, 2);
        service.run("2026-11", "AGGREGATE", 10, 0);
        assertThatThrownBy(() -> service.run("2026-11", "AGGREGATE", 10, 0)).isInstanceOf(ConflictException.class);
    }

    @Test
    void 새_attempt로_다시_돌려도_스냅샷_행이_늘지_않는다_멱등() {
        seed(20, 2);
        service.run("2026-11", "AGGREGATE", 5, 0);
        long rows = snapRows(), sum = snapSum();
        var again = service.run("2026-11", "AGGREGATE", 5, 1);
        assertThat(again.status()).isEqualTo("COMPLETED");
        assertThat(snapRows()).isEqualTo(rows);
        assertThat(snapSum()).isEqualTo(sum);
    }

    @Test
    void 중간에_실패하면_FAILED_이고_같은_파라미터로_재시작해_이어_간다() {
        seed(40, 2);
        var ids = jdbc.queryForList("select id from item order by id", Long.class);
        fault.failAt(ids.get(25)); // 청크 10 → 3번째 청크에서 실패
        var failed = service.run("2026-11", "AGGREGATE", 10, 0);
        assertThat(failed.status()).isEqualTo("FAILED");
        long partial = snapRows();
        assertThat(partial).isEqualTo(20); // 앞 두 청크는 커밋, 실패한 청크는 통째로 롤백
        assertThat(jdbc.queryForList("select 1 from accounting_period where ym='2026-11' and status='CLOSED'")).isEmpty();
        fault.clear();
        var ok = service.run("2026-11", "AGGREGATE", 10, 0);
        assertThat(ok.status()).isEqualTo("COMPLETED");
        assertThat(ok.readCount()).isEqualTo(20); // 이미 읽은 20건은 건너뛰고 나머지만 읽는다
        assertThat(snapRows()).isEqualTo(40);
    }

    @Test
    void 원장_합이_음수인_품목은_스킵되고_검증_단계에서_잡힌다() {
        seed(10, 2);
        Long bad = jdbc.queryForObject("select min(id) from item", Long.class);
        jdbc.update("insert into stock_ledger (item_id, change_qty, balance_after, ref_type, ref_no, move_date, created_at, created_by) values (?, -9999, 0, 'SHIPMENT', 'BAD', ?, current_timestamp, 'x')", bad, NOV);
        var o = service.run("2026-11", "AGGREGATE", 5, 0);
        assertThat(o.skipCount()).isEqualTo(1);
        assertThat(o.status()).isEqualTo("FAILED"); // 행 수 불일치로 검증 실패 → 기간은 닫히지 않는다
        assertThat(jdbc.queryForList("select 1 from accounting_period where status='CLOSED'")).isEmpty();
    }

    @Test
    void 같은_월을_동시에_두_번_실행하면_하나만_돈다() throws Exception {
        seed(2000, 5);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> c0 = () -> { go.await(); try { return service.run("2026-11", "PER_ITEM", 50, 0).status(); } catch (ConflictException e) { return "CONFLICT"; } };
        Callable<String> c1 = () -> { go.await(); try { return service.run("2026-11", "PER_ITEM", 50, 1).status(); } catch (ConflictException e) { return "CONFLICT"; } };
        Future<String> f0 = ex.submit(c0), f1 = ex.submit(c1);
        go.countDown();
        var r = java.util.List.of(f0.get(60, TimeUnit.SECONDS), f1.get(60, TimeUnit.SECONDS));
        ex.shutdown();
        assertThat(r).contains("COMPLETED");
        assertThat(snapRows()).isEqualTo(2000); // 어떤 경우에도 중복 행이 없다
        // 늦게 들어온 쪽이 락에 걸리거나(CONFLICT), 먼저 끝난 뒤 정상 완료할 수 있다. 둘 다 허용하고 데이터 불변식만 확인한다.
    }
}
