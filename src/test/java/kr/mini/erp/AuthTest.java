package kr.mini.erp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import kr.mini.erp.auth.*;
import kr.mini.erp.auth.AuthService.AuthException;
import kr.mini.erp.auth.AuthService.TokenPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuthTest {
    @Autowired MockMvc mvc;
    @Autowired AuthService auth;
    @Autowired AppUserRepository users;
    @Autowired RefreshTokenRepository tokens;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired SecurityProps props;
    final ObjectMapper om = new ObjectMapper();

    @BeforeEach
    void seed() {
        jdbc.update("delete from refresh_token");
        jdbc.update("delete from app_user");
        users.save(new AppUser("kim", encoder.encode("pw-kim-1234"), "CLERK"));
        users.save(new AppUser("boss", encoder.encode("pw-boss-1234"), "ADMIN"));
    }

    private long active(String family) { return tokens.countByFamilyIdAndStatus(family, RefreshToken.ACTIVE); }
    private String familyOf(String raw) { return tokens.findByTokenHash(AuthServiceTestAccess.hash(raw)).orElseThrow().getFamilyId(); }

    @Test
    void 로그인하면_액세스와_리프레시_토큰이_나오고_틀린_비밀번호는_401() throws Exception {
        TokenPair p = auth.login("kim", "pw-kim-1234");
        assertThat(p.accessToken()).isNotBlank();
        assertThat(p.refreshToken()).hasSizeGreaterThan(40);
        assertThatThrownBy(() -> auth.login("kim", "틀림")).isInstanceOf(AuthException.class);
        assertThatThrownBy(() -> auth.login("없는사람", "pw-kim-1234")).isInstanceOf(AuthException.class);
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"kim\",\"password\":\"틀림\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 리프레시_토큰은_DB에_원문이_아니라_해시로만_남는다() {
        TokenPair p = auth.login("kim", "pw-kim-1234");
        Long rawHits = jdbc.queryForObject("select count(*) from refresh_token where token_hash = ?", Long.class, p.refreshToken());
        assertThat(rawHits).isZero();
        assertThat(tokens.findByTokenHash(AuthServiceTestAccess.hash(p.refreshToken()))).isPresent();
    }

    @Test
    void 리프레시하면_새_토큰이_나오고_옛_토큰은_ROTATED가_된다() {
        TokenPair p1 = auth.login("kim", "pw-kim-1234");
        TokenPair p2 = auth.refresh(p1.refreshToken());
        assertThat(p2.refreshToken()).isNotEqualTo(p1.refreshToken());
        String fam = familyOf(p2.refreshToken());
        assertThat(familyOf(p1.refreshToken())).isEqualTo(fam);
        assertThat(tokens.findByTokenHash(AuthServiceTestAccess.hash(p1.refreshToken())).orElseThrow().getStatus()).isEqualTo(RefreshToken.ROTATED);
        assertThat(active(fam)).isEqualTo(1);
    }

    @Test
    void 이미_쓴_토큰을_다시_내면_401이고_같은_로그인의_토큰이_모두_폐기된다() {
        TokenPair p1 = auth.login("kim", "pw-kim-1234");
        TokenPair p2 = auth.refresh(p1.refreshToken());
        TokenPair p3 = auth.refresh(p2.refreshToken());
        String fam = familyOf(p3.refreshToken());
        assertThat(active(fam)).isEqualTo(1);

        assertThatThrownBy(() -> auth.refresh(p1.refreshToken())).isInstanceOf(AuthException.class).hasMessageContaining("이미 사용");

        assertThat(active(fam)).isZero();
        assertThatThrownBy(() -> auth.refresh(p3.refreshToken())).isInstanceOf(AuthException.class); // 정상 사용자의 최신 토큰도 막힌다
    }

    @Test
    void 다른_로그인의_토큰은_재사용_탐지에_영향받지_않는다() {
        TokenPair a1 = auth.login("kim", "pw-kim-1234");
        TokenPair b1 = auth.login("kim", "pw-kim-1234");
        TokenPair a2 = auth.refresh(a1.refreshToken());
        assertThatThrownBy(() -> auth.refresh(a1.refreshToken())).isInstanceOf(AuthException.class);
        assertThat(auth.refresh(b1.refreshToken()).refreshToken()).isNotBlank();
        assertThat(a2).isNotNull();
    }

    @Test
    void 같은_토큰으로_동시에_8번_리프레시하면_정확히_한_번만_성공한다() throws Exception {
        for (int round = 0; round < 5; round++) {
            TokenPair p = auth.login("kim", "pw-kim-1234");
            String fam = familyOf(p.refreshToken());
            int n = 8;
            ExecutorService ex = Executors.newFixedThreadPool(n);
            CyclicBarrier gate = new CyclicBarrier(n);
            List<Future<Boolean>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) fs.add(ex.submit(() -> {
                gate.await();
                try { auth.refresh(p.refreshToken()); return true; } catch (AuthException e) { return false; }
            }));
            int ok = 0;
            for (Future<Boolean> f : fs) if (f.get(30, TimeUnit.SECONDS)) ok++;
            ex.shutdown();
            assertThat(ok).as("round %d 성공 수", round).isEqualTo(1);
            assertThat(active(fam)).as("round %d 남은 ACTIVE", round).isZero(); // 경쟁에서 진 요청이 재사용으로 보고 가족을 폐기
        }
    }

    @Test
    void 만료된_리프레시_토큰은_거절되고_가족을_폐기하지는_않는다() {
        TokenPair p = auth.login("kim", "pw-kim-1234");
        jdbc.update("update refresh_token set expires_at = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(5)));
        assertThatThrownBy(() -> auth.refresh(p.refreshToken())).isInstanceOf(AuthException.class).hasMessageContaining("만료");
        assertThat(tokens.findByTokenHash(AuthServiceTestAccess.hash(p.refreshToken())).orElseThrow().getStatus()).isEqualTo(RefreshToken.ACTIVE);
    }

    @Test
    void 로그아웃하면_가족이_폐기되어_더_이상_갱신할_수_없다() {
        TokenPair p = auth.login("kim", "pw-kim-1234");
        auth.logout(p.refreshToken());
        assertThatThrownBy(() -> auth.refresh(p.refreshToken())).isInstanceOf(AuthException.class);
    }

    @Test
    void 비활성화한_사용자는_리프레시가_막힌다() {
        TokenPair p = auth.login("kim", "pw-kim-1234");
        jdbc.update("update app_user set enabled = false where username = 'kim'");
        assertThatThrownBy(() -> auth.refresh(p.refreshToken())).isInstanceOf(AuthException.class);
        assertThatThrownBy(() -> auth.login("kim", "pw-kim-1234")).isInstanceOf(AuthException.class);
    }

    @Test
    void 토큰_없이는_API가_401_변조_토큰도_401() throws Exception {
        mvc.perform(get("/api/audit-logs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reports/trial-balance").header("Authorization", "Bearer aaa.bbb.ccc")).andExpect(status().isUnauthorized());
        String forged = auth.login("kim", "pw-kim-1234").accessToken();
        String tampered = forged.substring(0, forged.length() - 3) + (forged.endsWith("AAA") ? "BBB" : "AAA");
        mvc.perform(get("/api/reports/trial-balance").header("Authorization", "Bearer " + tampered)).andExpect(status().isUnauthorized());
    }

    @Test
    void X_Actor_헤더로_사용자를_속일_수_없다() throws Exception {
        mvc.perform(get("/api/reports/trial-balance").header("X-Actor", "boss")).andExpect(status().isUnauthorized());
    }

    @Test
    void 역할별_권한_CLERK는_조회와_입출고만_ADMIN만_마감과_감사로그() throws Exception {
        String clerk = auth.login("kim", "pw-kim-1234").accessToken();
        String admin = auth.login("boss", "pw-boss-1234").accessToken();
        mvc.perform(get("/api/reports/trial-balance").header("Authorization", "Bearer " + clerk)).andExpect(status().isOk());
        mvc.perform(get("/api/audit-logs").header("Authorization", "Bearer " + clerk)).andExpect(status().isForbidden());
        mvc.perform(post("/api/periods/2026-11/close").header("Authorization", "Bearer " + clerk)).andExpect(status().isForbidden());
        mvc.perform(get("/api/audit-logs").header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
    }

    @Test
    void 만료된_액세스_토큰은_401() throws Exception {
        org.springframework.security.oauth2.jwt.JwtEncoder enc = org.springframework.test.util.ReflectionTestUtils.getField(auth, "jwt") instanceof org.springframework.security.oauth2.jwt.JwtEncoder e ? e : null;
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().subject("kim").issuedAt(Instant.now().minusSeconds(3600))
                .expiresAt(Instant.now().minusSeconds(1800)).claim("role", "ADMIN").build();
        String old = enc.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(), claims)).getTokenValue();
        mvc.perform(get("/api/reports/trial-balance").header("Authorization", "Bearer " + old)).andExpect(status().isUnauthorized());
    }
}
