package kr.mini.gw;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import kr.mini.oidc.CachingJwkSource;
import kr.mini.oidc.JwtSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** API 게이트웨이: 토큰 검증, 사용자 헤더 주입(외부에서 온 X-User-* 는 제거), 속도 제한, 라우팅. AI와 함께 작성한 코드다. */
@SpringBootApplication
public class Gateway {
    public static void main(String[] a) { SpringApplication.run(Gateway.class, a); }

    @Bean CachingJwkSource jwks(@Value("${oidc.jwks-uri}") String uri, @Value("${oidc.jwks-ttl-ms:300000}") long ttl, @Value("${oidc.jwks-stale-ms:0}") long stale,
                                @Value("${oidc.jwks-min-refetch-ms:10000}") long minRefetch, @Value("${oidc.jwks-timeout-ms:2000}") int timeout) {
        return new CachingJwkSource(uri, ttl, stale, minRefetch, timeout);
    }
    @Bean ReactiveJwtDecoder decoder(CachingJwkSource src, @Value("${oidc.issuer}") String iss, @Value("${oidc.audience}") String aud, @Value("${oidc.skew-seconds:5}") long skew) {
        return JwtSupport.reactive(JwtSupport.decoder(src, iss, aud, Duration.ofSeconds(skew)));
    }
}

@Configuration
@EnableWebFluxSecurity
class Security {
    @Bean SecurityWebFilterChain chain(ServerHttpSecurity http, ReactiveJwtDecoder dec) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of("http://localhost:3000")); cors.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS")); cors.setAllowedHeaders(List.of("*"));
        UrlBasedCorsConfigurationSource src = new UrlBasedCorsConfigurationSource(); src.registerCorsConfiguration("/**", cors);
        return http.cors(c -> c.configurationSource(src)).csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(a -> a.pathMatchers("/actuator/health", "/internal/**").permitAll().anyExchange().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtDecoder(dec).jwtAuthenticationConverter(new ReactiveJwtAuthenticationConverterAdapter(JwtSupport.converter()))))
            .build();
    }
}

/** 인증이 끝난 요청에서 외부가 보낸 X-User-* 를 모두 지우고 토큰에서 뽑은 값으로 다시 쓴다. */
@Component
class UserHeaderFilter implements GlobalFilter, Ordered {
    @Value("${gateway.strip-inbound-user-headers:true}") boolean strip;
    @Override public int getOrder() { return -1; }
    @Override public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
        return ReactiveSecurityContextHolder.getContext().map(c -> c.getAuthentication()).filter(a -> a instanceof JwtAuthenticationToken).cast(JwtAuthenticationToken.class)
            .map(a -> ex.mutate().request(r -> r.headers(h -> {
                if (strip) h.entrySet().removeIf(e -> e.getKey().toLowerCase().startsWith("x-user-"));
                Jwt j = a.getToken();
                h.set("X-User-Id", j.getSubject());
                h.set("X-User-Roles", String.join(",", a.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).sorted().toList()));
            })).build())
            .defaultIfEmpty(ex).flatMap(chain::filter);
    }
}

/** 사용자(sub)별 토큰 버킷 속도 제한. 메모리 안에서만 센다(게이트웨이를 여러 대 두면 대수만큼 허용량이 늘어난다). */
@Component
class RateLimitFilter implements GlobalFilter, Ordered {
    @Value("${gateway.rate-capacity:30}") double capacity;
    @Value("${gateway.rate-per-second:30}") double perSecond;
    private final Map<String, double[]> buckets = new ConcurrentHashMap<>();
    @Override public int getOrder() { return -2; }
    @Override public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
        return ReactiveSecurityContextHolder.getContext().map(c -> c.getAuthentication().getName()).defaultIfEmpty("anonymous").flatMap(user -> {
            double[] b = buckets.computeIfAbsent(user, k -> new double[]{capacity, System.nanoTime()});
            boolean ok;
            synchronized (b) {
                long now = System.nanoTime();
                b[0] = Math.min(capacity, b[0] + (now - b[1]) / 1e9 * perSecond); b[1] = now;
                ok = b[0] >= 1; if (ok) b[0] -= 1;
            }
            if (ok) return chain.filter(ex);
            ex.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS); ex.getResponse().getHeaders().set("Retry-After", "1");
            return ex.getResponse().setComplete();
        });
    }
}

@RestController
class Internal {
    private final CachingJwkSource jwks;
    Internal(CachingJwkSource jwks) { this.jwks = jwks; }
    @GetMapping("/internal/jwks") Map<String, Object> stats() { return jwks.stats(); }
    @PostMapping("/internal/jwks/clear") void clear() { jwks.clear(); }
    @PostMapping("/internal/jwks/config") void cfg(@RequestParam(required = false) Long ttl, @RequestParam(required = false) Long stale, @RequestParam(required = false) Long minRefetch) { jwks.configure(ttl, stale, minRefetch); }
}
