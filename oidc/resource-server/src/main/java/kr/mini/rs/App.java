package kr.mini.rs;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.*;
import kr.mini.oidc.CachingJwkSource;
import kr.mini.oidc.JwtSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

/** 리소스 서버. auth.mode=jwt(기본): 토큰을 직접 검증. auth.mode=header-trust: 게이트웨이가 넣은 헤더만 믿는다(우회 실험용, 위험). AI와 함께 작성한 코드다. */
@SpringBootApplication
public class App {
    public static void main(String[] a) { SpringApplication.run(App.class, a); }

    @Bean CachingJwkSource jwks(@Value("${oidc.jwks-uri}") String uri, @Value("${oidc.jwks-ttl-ms:300000}") long ttl, @Value("${oidc.jwks-stale-ms:0}") long stale,
                                @Value("${oidc.jwks-min-refetch-ms:10000}") long minRefetch, @Value("${oidc.jwks-timeout-ms:2000}") int timeout) {
        return new CachingJwkSource(uri, ttl, stale, minRefetch, timeout);
    }

    @Bean JwtDecoder jwtDecoder(CachingJwkSource src, @Value("${oidc.issuer}") String iss, @Value("${oidc.audience}") String aud, @Value("${oidc.skew-seconds:5}") long skew) {
        return JwtSupport.decoder(src, iss, aud, Duration.ofSeconds(skew));
    }
}

@Configuration
@EnableMethodSecurity
class SecurityConfig {
    @Bean SecurityFilterChain chain(HttpSecurity http, @Value("${auth.mode:jwt}") String mode) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health", "/internal/**").permitAll().anyRequest().authenticated());
        if (mode.equals("header-trust")) http.addFilterBefore(new HeaderTrustFilter(), BasicAuthenticationFilter.class);
        else http.oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(JwtSupport.converter())));
        return http.build();
    }
}

/** 게이트웨이가 넣은 X-User-* 헤더를 그대로 믿는다. 게이트웨이를 우회할 수 있으면 누구나 헤더를 위조할 수 있다. */
class HeaderTrustFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String user = req.getHeader("X-User-Id"), roles = req.getHeader("X-User-Roles");
        if (user != null && roles != null) {
            List<SimpleGrantedAuthority> auth = Arrays.stream(roles.split(",")).map(r -> new SimpleGrantedAuthority("ROLE_" + r.trim())).toList();
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, "n/a", auth));
        }
        chain.doFilter(req, res);
    }
}

@RestController
class Api {
    private final Map<String, Integer> stock = new java.util.concurrent.ConcurrentHashMap<>(Map.of("ITM-1", 100, "ITM-2", 50));
    private final CachingJwkSource jwks;
    Api(CachingJwkSource jwks) { this.jwks = jwks; }

    @GetMapping("/api/me")
    Map<String, Object> me(Authentication a, jakarta.servlet.http.HttpServletRequest req) {
        Object sub = a.getPrincipal() instanceof Jwt j ? j.getSubject() : a.getName();
        Map<String, String> userHeaders = new java.util.TreeMap<>();
        for (String n : java.util.Collections.list(req.getHeaderNames())) if (n.toLowerCase().startsWith("x-user-")) userHeaders.put(n.toLowerCase(), req.getHeader(n));
        return Map.of("sub", String.valueOf(sub), "roles", a.getAuthorities().stream().map(Object::toString).sorted().toList(), "userHeaders", userHeaders);
    }

    @GetMapping("/api/stocks") @PreAuthorize("hasAnyRole('VIEWER','STOCK_MANAGER','ADMIN')")
    Map<String, Integer> list() { return stock; }

    @PostMapping("/api/stocks/{id}/adjust") @PreAuthorize("hasAnyRole('STOCK_MANAGER','ADMIN')")
    Map<String, Object> adjust(@PathVariable String id, @RequestParam int delta) { return Map.of("id", id, "qty", stock.merge(id, delta, Integer::sum)); }

    @DeleteMapping("/api/stocks/{id}") @PreAuthorize("hasRole('ADMIN')")
    Map<String, Object> delete(@PathVariable String id) { stock.remove(id); return Map.of("deleted", id); }

    // 실험용: JWKS 캐시 상태와 설정. 운영에는 두지 않는다.
    @GetMapping("/internal/jwks") Map<String, Object> stats() { return jwks.stats(); }
    @PostMapping("/internal/jwks/clear") void clear() { jwks.clear(); }
    @PostMapping("/internal/jwks/config") void cfg(@RequestParam(required = false) Long ttl, @RequestParam(required = false) Long stale, @RequestParam(required = false) Long minRefetch) { jwks.configure(ttl, stale, minRefetch); }
}
