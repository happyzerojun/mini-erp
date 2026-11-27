package kr.mini.erp.batch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 청크 크기·읽기 방식·인덱스 유무에 따른 월 마감 스냅샷 시간 실측. 평소 테스트에서는 돌지 않는다.
 * 실행: mvn test -Dtest=BatchBenchmark -Dbench=true -Dbench.items=10000 -Dbench.ledger=10
 * 결과는 results/batch-benchmark-{items}x{ledger}.md 에 쓴다. 한 조합당 1회 실행이라 편차는 모른다(README 한계 참고).
 */
@EnabledIfSystemProperty(named = "bench", matches = "true")
class BatchBenchmark extends BatchTestBase {

    @Test
    void run() throws Exception {
        int items = Integer.getInteger("bench.items", 10_000);
        int per = Integer.getInteger("bench.ledger", 10);
        int[] chunks = {100, 1000, 5000};
        long t0 = System.nanoTime();
        seed(items, per);
        long seedMs = (System.nanoTime() - t0) / 1_000_000;
        long ledgerRows = jdbc.queryForObject("select count(*) from stock_ledger", Long.class);

        List<String> rows = new ArrayList<>();
        int attempt = 0;
        for (String mode : new String[]{"AGGREGATE", "PER_ITEM"}) {
            for (int c : chunks) {
                if (mode.equals("PER_ITEM") && items * (long) per > 300_000 && c == 100) { /* 아래 인덱스 없는 조합과 같이 오래 걸리면 생략하지 않고 그대로 잰다 */ }
                jdbc.update("delete from stock_snapshot");
                jdbc.update("delete from accounting_period");
                var o = service.run("2026-11", mode, c, attempt++);
                rows.add(row(mode, "있음", c, o));
            }
        }
        // 인덱스 영향: PER_ITEM에서 (item_id, id) 인덱스를 빼고 한 번만 잰다. 품목마다 원장 전체를 훑게 되므로 느려진다.
        if (items * (long) per <= 200_000) {
            jdbc.execute("drop index ix_ledger_item_id");
            jdbc.update("delete from stock_snapshot");
            jdbc.update("delete from accounting_period");
            var o = service.run("2026-11", "PER_ITEM", 1000, attempt++);
            rows.add(row("PER_ITEM", "없음", 1000, o));
            jdbc.execute("create index ix_ledger_item_id on stock_ledger (item_id, id)");
        } else {
            rows.add("| PER_ITEM | 없음 | - | 측정하지 않음(원장 " + ledgerRows + "건 × 품목 " + items + "개 풀스캔은 너무 오래 걸림) | - | - |");
        }

        StringBuilder sb = new StringBuilder();
        sb.append("# 월 마감 배치 실측: 품목 ").append(items).append("개, 원장 ").append(ledgerRows).append("건\n\n");
        sb.append("- 데이터 적재 ").append(seedMs).append(" ms (JDBC 배치 INSERT, 측정 대상 아님)\n");
        sb.append("- DB: H2 인메모리(PostgreSQL 모드), JVM 최대 힙 ").append(Runtime.getRuntime().maxMemory() / 1024 / 1024).append(" MB, CPU 코어 ")
          .append(Runtime.getRuntime().availableProcessors()).append("개, ").append(System.getProperty("os.name")).append(" ").append(System.getProperty("os.arch")).append("\n");
        sb.append("- 조합당 1회 측정. JIT 워밍업 포함, 반복 평균 아님.\n\n");
        sb.append("| 읽기 방식 | (item_id,id) 인덱스 | 청크 | 소요(ms) | 읽은 건 | 쓴 건 |\n|---|---|---|---|---|---|\n");
        rows.forEach(r -> sb.append(r).append('\n'));
        Files.createDirectories(Path.of("results"));
        Files.writeString(Path.of("results/batch-benchmark-" + items + "x" + per + ".md"), sb.toString());
        System.out.println(sb);
    }

    private static String row(String mode, String idx, int chunk, MonthCloseService.Outcome o) {
        return "| " + mode + " | " + idx + " | " + chunk + " | " + o.millis() + " | " + o.readCount() + " | " + o.writeCount() + " |";
    }
}
