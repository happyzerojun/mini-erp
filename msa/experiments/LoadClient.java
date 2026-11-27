import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 출고 부하 생성기. 사용: java LoadClient.java <baseUrl> <itemIds,콤마> <ops> <threads> [date]
 * 출력(한 줄씩 key=value): ok, errors, status_<코드>, p50_ms, p95_ms, p99_ms, max_ms, total_ms, tps
 */
public class LoadClient {
    public static void main(String[] a) throws Exception {
        String base = a[0];
        long[] ids = Arrays.stream(a[1].split(",")).mapToLong(Long::parseLong).toArray();
        int ops = Integer.parseInt(a[2]), threads = Integer.parseInt(a[3]);
        String date = a.length > 4 ? a[4] : null;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).executor(Executors.newFixedThreadPool(threads)).build();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger next = new AtomicInteger();
        List<Long> lat = Collections.synchronizedList(new ArrayList<>());
        ConcurrentHashMap<Integer, AtomicInteger> status = new ConcurrentHashMap<>();
        long t0 = System.nanoTime();
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < threads; t++) fs.add(pool.submit(() -> {
            int i;
            while ((i = next.getAndIncrement()) < ops) {
                String body = "{\"itemId\":" + ids[i % ids.length] + ",\"qty\":1,\"unitPrice\":150" + (date == null ? "" : ",\"date\":\"" + date + "\"") + "}";
                HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/stock/shipments")).timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
                long s = System.nanoTime();
                int code;
                try { code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode(); } catch (Exception e) { code = -1; }
                lat.add((System.nanoTime() - s) / 1000);
                status.computeIfAbsent(code, k -> new AtomicInteger()).incrementAndGet();
            }
        }));
        for (Future<?> f : fs) f.get();
        long totalMs = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown(); System.exit(report(lat, status, totalMs, ops));
    }

    static int report(List<Long> lat, Map<Integer, AtomicInteger> status, long totalMs, int ops) {
        List<Long> l = new ArrayList<>(lat); Collections.sort(l);
        int ok = status.getOrDefault(200, new AtomicInteger()).get();
        System.out.println("ok=" + ok);
        System.out.println("errors=" + (ops - ok));
        new TreeMap<>(status).forEach((k, v) -> System.out.println("status_" + k + "=" + v.get()));
        System.out.printf("p50_ms=%.1f%n", l.get(l.size() / 2) / 1000.0);
        System.out.printf("p95_ms=%.1f%n", l.get((int) (l.size() * 0.95)) / 1000.0);
        System.out.printf("p99_ms=%.1f%n", l.get((int) (l.size() * 0.99)) / 1000.0);
        System.out.printf("max_ms=%.1f%n", l.get(l.size() - 1) / 1000.0);
        System.out.println("total_ms=" + totalMs);
        System.out.printf("tps=%.0f%n", ops * 1000.0 / totalMs);
        return 0;
    }
}
