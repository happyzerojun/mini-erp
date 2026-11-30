package lab;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** [수정] 검증된 라이브러리(jjwt), HS256 고정, 32바이트 이상 비밀(환경 변수 또는 기동 시 무작위), 만료 15분. alg=none 은 거절된다. */
@Component
@Profile("hardened")
public class StrictTokenService implements TokenService {
    private final SecretKey key;

    public StrictTokenService(@Value("${lab.jwt-secret:}") String secret) {
        byte[] bytes;
        if (secret == null || secret.length() < 32) { bytes = new byte[32]; new SecureRandom().nextBytes(bytes); }   // 환경 변수가 없으면 재시작마다 바뀌는 무작위 키
        else bytes = secret.getBytes(StandardCharsets.UTF_8);
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    @Override public String issue(String username, String role) {
        Instant now = Instant.now();
        return Jwts.builder().subject(username).claim("role", role).issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(900))).signWith(key, Jwts.SIG.HS256).compact();
    }

    @Override public Optional<Principal> verify(String token) {
        try {
            var claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();   // 서명 없는 토큰·다른 알고리즘·만료는 예외
            return Optional.of(new Principal(claims.getSubject(), claims.get("role", String.class)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
