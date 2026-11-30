package kr.mini.erp.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 액세스 토큰은 짧게(기본 15분), 리프레시 토큰은 한 번만 쓸 수 있게 한다.
 * 이미 쓴 리프레시 토큰이 다시 오면 탈취로 보고 같은 로그인에서 나온 토큰 전체를 폐기한다.
 */
@Service
public class AuthService {
    public record TokenPair(String accessToken, String refreshToken, long expiresInSeconds) {}

    public static class AuthException extends RuntimeException {
        public AuthException(String m) { super(m); }
    }

    private enum Fail { NONE, UNKNOWN, EXPIRED, REUSED, REVOKED }
    private record Outcome(Fail fail, TokenPair pair) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final RefreshTokenRepository tokens;
    private final PasswordEncoder encoder;
    private final JwtEncoder jwt;
    private final SecurityProps props;
    private final TransactionTemplate tx;
    /** 없는 사용자에게도 같은 시간만큼 해시 비교를 해서 응답 시간으로 계정 존재를 알 수 없게 한다. */
    private final String dummyHash;

    public AuthService(AppUserRepository users, RefreshTokenRepository tokens, PasswordEncoder encoder,
                       JwtEncoder jwt, SecurityProps props, TransactionTemplate tx) {
        this.users = users; this.tokens = tokens; this.encoder = encoder; this.jwt = jwt; this.props = props; this.tx = tx;
        this.dummyHash = encoder.encode("dummy-" + UUID.randomUUID());
    }

    public TokenPair login(String username, String password) {
        AppUser u = users.findByUsername(username).orElse(null);
        boolean ok = encoder.matches(password, u == null ? dummyHash : u.getPasswordHash());
        if (u == null || !ok || !u.isEnabled()) throw new AuthException("아이디 또는 비밀번호가 올바르지 않다");
        return tx.execute(s -> issue(u, UUID.randomUUID().toString()));
    }

    public TokenPair refresh(String rawToken) {
        Outcome o = tx.execute(s -> rotate(rawToken));
        if (o.fail() != Fail.NONE) throw new AuthException(message(o.fail()));
        return o.pair();
    }

    public void logout(String rawToken) {
        tx.executeWithoutResult(s -> tokens.findByTokenHash(hash(rawToken)).ifPresent(t -> tokens.revokeFamily(t.getFamilyId())));
    }

    private Outcome rotate(String rawToken) {
        RefreshToken t = tokens.findByTokenHash(hash(rawToken)).orElse(null);
        if (t == null) return new Outcome(Fail.UNKNOWN, null);
        if (RefreshToken.REVOKED.equals(t.getStatus())) return new Outcome(Fail.REVOKED, null);
        if (!RefreshToken.ACTIVE.equals(t.getStatus())) {
            tokens.revokeFamily(t.getFamilyId());
            return new Outcome(Fail.REUSED, null);
        }
        if (t.getExpiresAt().isBefore(Instant.now())) return new Outcome(Fail.EXPIRED, null);
        if (tokens.markRotatedIfActive(t.getId()) != 1) {
            // 읽은 뒤 다른 요청이 먼저 이 토큰을 썼다. 같은 토큰을 두 번 낸 것이므로 재사용으로 본다.
            tokens.revokeFamily(t.getFamilyId());
            return new Outcome(Fail.REUSED, null);
        }
        AppUser u = users.findById(t.getUserId()).filter(AppUser::isEnabled).orElse(null);
        if (u == null) {
            tokens.revokeFamily(t.getFamilyId());
            return new Outcome(Fail.REVOKED, null);
        }
        return new Outcome(Fail.NONE, issue(u, t.getFamilyId()));
    }

    private TokenPair issue(AppUser u, String familyId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(u.getUsername()).issuedAt(now)
                .expiresAt(now.plus(props.accessTtl())).claim("role", u.getRole()).build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.save(new RefreshToken(familyId, u.getId(), hash(refresh), now.plus(props.refreshTtl())));
        return new TokenPair(access, refresh, props.accessTtl().toSeconds());
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String message(Fail f) {
        return switch (f) {
            case REUSED -> "이미 사용한 리프레시 토큰이다. 이 로그인의 토큰을 모두 폐기했다";
            case EXPIRED -> "리프레시 토큰이 만료됐다";
            default -> "유효하지 않은 리프레시 토큰이다";
        };
    }
}
