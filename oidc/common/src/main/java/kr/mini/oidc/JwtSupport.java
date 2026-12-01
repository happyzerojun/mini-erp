package kr.mini.oidc;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

public final class JwtSupport {
    private JwtSupport() {}

    /** 서명(RS256 고정), 만료·nbf, issuer, audience 를 모두 검증한다. alg 는 서버가 정하므로 none, HS256 혼동 공격은 막힌다. */
    public static NimbusJwtDecoder decoder(JWKSource<SecurityContext> source, String issuer, String audience, Duration skew) {
        DefaultJWTProcessor<SecurityContext> p = new DefaultJWTProcessor<>();
        p.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, source));
        p.setJWTClaimsSetVerifier((claims, ctx) -> { });                    // 클레임 검증은 아래 Spring 검증기가 맡는다
        NimbusJwtDecoder d = new NimbusJwtDecoder(p);
        d.setJwtValidator(validators(issuer, audience, skew));
        return d;
    }

    public static OAuth2TokenValidator<Jwt> validators(String issuer, String audience, Duration skew) {
        return new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(skew), new JwtIssuerValidator(issuer),
                new JwtClaimValidator<Object>("aud", aud -> aud instanceof Collection<?> c && c.contains(audience)));
    }

    public static ReactiveJwtDecoder reactive(JwtDecoder blocking) {
        return token -> Mono.fromCallable(() -> blocking.decode(token)).subscribeOn(Schedulers.boundedElastic());
    }

    /** Keycloak 의 realm_access.roles 를 ROLE_ 권한으로 바꾼다. */
    public static JwtAuthenticationConverter converter() {
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(jwt -> {
            Object ra = jwt.getClaim("realm_access");
            if (!(ra instanceof Map<?, ?> m) || !(m.get("roles") instanceof List<?> roles)) return List.<GrantedAuthority>of();
            return roles.stream().map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r)).toList();
        });
        return c;
    }
}
