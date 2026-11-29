package kr.mini.ha;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/** 품목 조회. cache-aside 이고, 캐시가 비는 순간 몰리는 요청(스탬피드)은 Redis 락으로 막는다. */
@Service
public class ItemService {

    private final StringRedisTemplate redis;
    private final JdbcTemplate read;
    private final int ttlSec;
    private final int delayMs;
    private final boolean guard;
    private final String instance;

    final AtomicLong hits = new AtomicLong();
    final AtomicLong misses = new AtomicLong();
    final AtomicLong dbLoads = new AtomicLong();
    final AtomicLong lockWaits = new AtomicLong();
    final AtomicLong waitFallbacks = new AtomicLong();
    final AtomicLong redisErrors = new AtomicLong();
    /** Redis 가 실패하면 이 시각까지는 Redis 를 건너뛰고 곧바로 DB 로 간다(요청마다 타임아웃을 기다리지 않으려고). */
    private volatile long redisSkipUntil = 0;
    private static final long REDIS_SKIP_MS = 5000;

    public ItemService(StringRedisTemplate redis, @Qualifier("readJdbc") JdbcTemplate read,
                       @Value("${ha.item.ttl-sec}") int ttlSec, @Value("${ha.item.load-delay-ms}") int delayMs,
                       @Value("${ha.item.stampede-guard}") boolean guard, @Value("${ha.instance}") String instance) {
        this.redis = redis; this.read = read; this.ttlSec = ttlSec; this.delayMs = delayMs;
        this.guard = guard; this.instance = instance;
    }

    /** 반환: [JSON, 출처(cache|db)] */
    public String[] get(long id) {
        String key = "item:" + id;
        String cached = redisGet(key);
        if (cached != null) { hits.incrementAndGet(); return new String[]{cached, "cache"}; }
        misses.incrementAndGet();

        if (!guard) return new String[]{loadAndStore(id, key), "db"};

        String lockKey = "lock:" + key;
        Boolean got = redisLock(lockKey);
        if (Boolean.TRUE.equals(got)) {
            try {
                // 락을 잡는 사이 다른 인스턴스가 이미 채웠을 수 있다
                String again = redisGet(key);
                if (again != null) return new String[]{again, "cache"};
                return new String[]{loadAndStore(id, key), "db"};
            } finally {
                try { redis.delete(lockKey); } catch (Exception ignored) { }
            }
        }
        if (got == null) return new String[]{loadAndStore(id, key), "db"}; // Redis 장애: 보호 없이 DB 로

        // 락을 못 잡았으면 채워질 때까지 20ms 간격으로 최대 1초 기다린다
        lockWaits.incrementAndGet();
        for (int i = 0; i < 50; i++) {
            sleep(20);
            String v = redisGet(key);
            if (v != null) { hits.incrementAndGet(); return new String[]{v, "cache"}; }
        }
        waitFallbacks.incrementAndGet();
        return new String[]{loadAndStore(id, key), "db"};
    }

    private String loadAndStore(long id, String key) {
        dbLoads.incrementAndGet();
        List<Map<String, Object>> rows = read.queryForList(
                "select i.id, i.name, i.price from items i, (select pg_sleep(?::float8)) s where i.id = ?",
                delayMs / 1000.0, id);
        if (rows.isEmpty()) throw new NotFound();
        Map<String, Object> r = rows.get(0);
        String json = "{\"id\":" + r.get("id") + ",\"name\":\"" + r.get("name") + "\",\"price\":" + r.get("price") + "}";
        if (redisSkipped()) return json;
        try {
            // 같은 시각에 채운 키가 한꺼번에 만료되지 않게 TTL 에 최대 10% 흩뿌림을 준다
            long ttl = ttlSec + ThreadLocalRandom.current().nextLong(Math.max(1, ttlSec / 10));
            redis.opsForValue().set(key, json, Duration.ofSeconds(ttl));
        } catch (Exception e) { redisFailed(); }
        return json;
    }

    private boolean redisSkipped() { return System.currentTimeMillis() < redisSkipUntil; }

    private void redisFailed() {
        redisErrors.incrementAndGet();
        redisSkipUntil = System.currentTimeMillis() + REDIS_SKIP_MS;
    }

    private String redisGet(String key) {
        if (redisSkipped()) return null;
        try { return redis.opsForValue().get(key); }
        catch (Exception e) { redisFailed(); return null; }
    }

    private Boolean redisLock(String key) {
        if (redisSkipped()) return null;
        try { return redis.opsForValue().setIfAbsent(key, instance, Duration.ofSeconds(3)); }
        catch (Exception e) { redisFailed(); return null; }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public void evict(long id) { redis.delete("item:" + id); }

    public Map<String, Long> stats() {
        return Map.of("hits", hits.get(), "misses", misses.get(), "dbLoads", dbLoads.get(),
                "lockWaits", lockWaits.get(), "waitFallbacks", waitFallbacks.get(), "redisErrors", redisErrors.get());
    }

    public void reset() {
        hits.set(0); misses.set(0); dbLoads.set(0); lockWaits.set(0); waitFallbacks.set(0); redisErrors.set(0);
    }

    public static class NotFound extends RuntimeException { }
}
