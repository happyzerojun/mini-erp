package kr.mini.oidc;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.net.URL;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JWKS 캐시. 실험에서 동작을 바꿔 보려고 직접 만들었다.
 * ttl: 이 시간이 지나면 다시 받는다. staleIfError: 갱신이 실패하면 ttl 이 지난 키라도 이 시간까지는 계속 쓴다(0 이면 쓰지 않음).
 * minRefetch: 알 수 없는 kid 를 만났을 때 다시 받는 최소 간격(가짜 kid 로 JWKS 를 계속 두드리는 것을 막는다).
 */
public class CachingJwkSource implements JWKSource<SecurityContext> {
    private final String uri;
    private volatile long ttlMs, staleIfErrorMs, minRefetchMs;
    private final int timeoutMs;
    private volatile JWKSet cached;
    private volatile long fetchedAt, lastAttemptAt;
    public final AtomicLong hits = new AtomicLong(), misses = new AtomicLong(), refreshes = new AtomicLong(), failures = new AtomicLong(), staleServes = new AtomicLong();
    public volatile long lastFetchMs;

    public CachingJwkSource(String uri, long ttlMs, long staleIfErrorMs, long minRefetchMs, int timeoutMs) {
        this.uri = uri; this.ttlMs = ttlMs; this.staleIfErrorMs = staleIfErrorMs; this.minRefetchMs = minRefetchMs; this.timeoutMs = timeoutMs;
    }

    @Override
    public List<JWK> get(JWKSelector selector, SecurityContext context) throws KeySourceException {
        long now = System.currentTimeMillis();
        JWKSet set = cached;
        if (set == null || now - fetchedAt > ttlMs) { set = refresh(now); misses.incrementAndGet(); } else hits.incrementAndGet();
        List<JWK> found = selector.select(set);
        if (found.isEmpty() && now - lastAttemptAt >= minRefetchMs) { set = refresh(now); found = selector.select(set); }   // 키 로테이션: 모르는 kid
        return found;
    }

    private synchronized JWKSet refresh(long now) throws KeySourceException {
        if (cached != null && lastAttemptAt >= now && now - fetchedAt <= ttlMs) return cached;     // 다른 스레드가 방금 갱신함
        long t = System.nanoTime();
        try {
            JWKSet s = JWKSet.load(new URL(uri), timeoutMs, timeoutMs, 512 * 1024);
            cached = s; fetchedAt = System.currentTimeMillis(); lastAttemptAt = fetchedAt; refreshes.incrementAndGet();
            lastFetchMs = (System.nanoTime() - t) / 1_000_000;
            return s;
        } catch (Exception e) {
            failures.incrementAndGet(); lastAttemptAt = System.currentTimeMillis(); lastFetchMs = (System.nanoTime() - t) / 1_000_000;
            if (cached != null && staleIfErrorMs > 0 && now - fetchedAt <= ttlMs + staleIfErrorMs) { staleServes.incrementAndGet(); return cached; }
            throw new KeySourceException("JWKS 조회 실패: " + e.getMessage(), e);
        }
    }

    public synchronized void clear() { cached = null; fetchedAt = 0; lastAttemptAt = 0; }
    public void configure(Long ttlMs, Long staleIfErrorMs, Long minRefetchMs) {
        if (ttlMs != null) this.ttlMs = ttlMs; if (staleIfErrorMs != null) this.staleIfErrorMs = staleIfErrorMs; if (minRefetchMs != null) this.minRefetchMs = minRefetchMs;
    }
    public java.util.Map<String, Object> stats() {
        return java.util.Map.of("hits", hits.get(), "misses", misses.get(), "refreshes", refreshes.get(), "failures", failures.get(), "staleServes", staleServes.get(),
                "lastFetchMs", lastFetchMs, "cacheAgeMs", cached == null ? -1 : System.currentTimeMillis() - fetchedAt, "kids", cached == null ? List.of() : cached.getKeys().stream().map(JWK::getKeyID).toList());
    }
}
