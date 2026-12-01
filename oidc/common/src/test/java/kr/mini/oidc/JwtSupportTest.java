package kr.mini.oidc;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.oauth2.jwt.*;

/** 네트워크 없이 검증기 규칙을 확인한다: 서명, alg, 만료, nbf, issuer, audience. */
class JwtSupportTest {
    static RSAKey key, other;
    static JwtDecoder dec;
    static final String ISS = "http://idp/realms/erp", AUD = "erp-api";

    @BeforeAll static void init() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("k1").generate(); other = new RSAKeyGenerator(2048).keyID("k1").generate();
        dec = JwtSupport.decoder(new ImmutableJWKSet<>(new JWKSet(key.toPublicJWK())), ISS, AUD, Duration.ofSeconds(5));
    }

    static JWTClaimsSet.Builder good() {
        Date now = new Date();
        return new JWTClaimsSet.Builder().issuer(ISS).audience(AUD).subject("u1").issueTime(now).notBeforeTime(new Date(now.getTime() - 1000)).expirationTime(new Date(now.getTime() + 60_000)).claim("realm_access", Map.of("roles", List.of("VIEWER")));
    }
    static String sign(JWTClaimsSet c, RSAKey k) throws Exception {
        SignedJWT j = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").type(JOSEObjectType.JWT).build(), c); j.sign(new RSASSASigner(k)); return j.serialize();
    }

    @Test void valid() throws Exception { assertEquals("u1", dec.decode(sign(good().build(), key)).getSubject()); }
    @Test void expired() { assertThrows(JwtException.class, () -> dec.decode(sign(good().expirationTime(new Date(System.currentTimeMillis() - 60_000)).build(), key))); }
    @Test void notYetValid() { assertThrows(JwtException.class, () -> dec.decode(sign(good().notBeforeTime(new Date(System.currentTimeMillis() + 60_000)).build(), key))); }
    @Test void wrongIssuer() { assertThrows(JwtException.class, () -> dec.decode(sign(good().issuer("http://evil").build(), key))); }
    @Test void wrongAudience() { assertThrows(JwtException.class, () -> dec.decode(sign(good().audience("other-api").build(), key))); }
    @Test void signedByAttackerKeySameKid() { assertThrows(JwtException.class, () -> dec.decode(sign(good().build(), other))); }
    @Test void algNone() {
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes());
        String p = Base64.getUrlEncoder().withoutPadding().encodeToString(good().build().toString().getBytes());
        assertThrows(JwtException.class, () -> dec.decode(h + "." + p + "."));
    }
    @Test void hs256WithPublicKeyAsSecret() throws Exception {
        SignedJWT j = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("k1").build(), good().build());
        j.sign(new MACSigner(key.toPublicJWK().toRSAPublicKey().getEncoded().length >= 32 ? Arrays.copyOf(key.toPublicJWK().toRSAPublicKey().getEncoded(), 64) : new byte[64]));
        assertThrows(JwtException.class, () -> dec.decode(j.serialize()));
    }
    @Test void tamperedPayload() throws Exception {
        String t = sign(good().build(), key); String[] p = t.split("\\.");
        String evil = Base64.getUrlEncoder().withoutPadding().encodeToString(good().claim("realm_access", Map.of("roles", List.of("ADMIN"))).build().toString().getBytes());
        assertThrows(JwtException.class, () -> dec.decode(p[0] + "." + evil + "." + p[2]));
    }
    @Test void rolesMapped() throws Exception {
        var auth = JwtSupport.converter().convert(dec.decode(sign(good().claim("realm_access", Map.of("roles", List.of("ADMIN", "VIEWER"))).build(), key)));
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")));
    }
}
