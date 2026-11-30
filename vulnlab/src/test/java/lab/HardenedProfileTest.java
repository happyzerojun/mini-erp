package lab;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;

/** 회귀 방지: 같은 공격이 전부 막혀야 하고, 보안 헤더와 BCrypt 형식도 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:hard;DB_CLOSE_DELAY=-1", "lab.jwt-secret=0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c4b5a69788796a5b4c3d2e1f0"})
@ActiveProfiles("hardened")
class HardenedProfileTest extends AttackSuite {
    @Override boolean vulnerable() { return false; }

    @Test void securityHeadersPresent() {
        var h = get("/hello", Map.of("name", "x"), null).getHeaders();
        assertThat(h.getFirst("Content-Security-Policy")).contains("default-src 'self'");
        assertThat(h.getFirst("Strict-Transport-Security")).isNotBlank();
        assertThat(h.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(h.getFirst("X-Frame-Options")).isEqualTo("DENY");
    }

    @Test void malformedJsonIs400NotServerError() {
        var r = rest.exchange("http://localhost:" + port + "/api/login", HttpMethod.POST,
                new org.springframework.http.HttpEntity<>("{\"bad", headers(null)), String.class);
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(String.valueOf(r.getBody())).doesNotContain("Exception").doesNotContain("stack");
    }

    @Test void unknownPathIs404() {
        assertThat(get("/no-such-path", Map.of(), null).getStatusCode().value()).isEqualTo(404);
    }

    @Test void passwordHashNeverReturned() throws Exception {
        String b = String.valueOf(get("/api/profile", Map.of(), login("alice", "alice-pass")).getBody());
        assertThat(b).doesNotContain("$2a$").doesNotContain("password_hash").doesNotContainIgnoringCase("passwordHash");
    }
}
