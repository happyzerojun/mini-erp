package lab;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 같은 공격 12개를 두 프로파일에 똑같이 던진다. 취약 프로파일에서는 공격이 성공해야 하고(스위트가 공격을 실제로 재현한다는 증거),
 * 하드닝 프로파일에서는 모두 막혀야 한다(회귀 방지). 대상은 이 JVM 안의 임시 포트뿐이다.
 */
abstract class AttackSuite {
    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    final ObjectMapper om = new ObjectMapper();

    abstract boolean vulnerable();

    ResponseEntity<String> get(String path, Map<String, String> q, String token) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString("http://localhost:" + port + path);
        q.forEach(b::queryParam);
        URI uri = b.build().encode().toUri();
        return rest.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers(token)), String.class);
    }

    ResponseEntity<String> send(HttpMethod m, String path, Object body, String token) {
        return rest.exchange("http://localhost:" + port + path, m, new HttpEntity<>(body, headers(token)), String.class);
    }

    HttpHeaders headers(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) h.setBearerAuth(token);
        return h;
    }

    String login(String u, String p) throws Exception {
        ResponseEntity<String> r = send(HttpMethod.POST, "/api/login", Map.of("username", u, "password", p), null);
        if (!r.getStatusCode().is2xxSuccessful()) return null;
        JsonNode n = om.readTree(r.getBody());
        return n.path("token").asText(null);
    }

    String forge(String alg, String secret, String sub, String role) throws Exception {
        Base64.Encoder e = Base64.getUrlEncoder().withoutPadding();
        String h = e.encodeToString(("{\"alg\":\"" + alg + "\",\"typ\":\"JWT\"}").getBytes(StandardCharsets.UTF_8));
        String p = e.encodeToString(("{\"sub\":\"" + sub + "\",\"role\":\"" + role + "\"}").getBytes(StandardCharsets.UTF_8));
        if (alg.equals("none")) return h + "." + p + ".";
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return h + "." + p + "." + e.encodeToString(mac.doFinal((h + "." + p).getBytes(StandardCharsets.UTF_8)));
    }

    void expect(boolean attackSucceeded, String what) {
        assertThat(attackSucceeded).as(what + " (취약=" + vulnerable() + ")").isEqualTo(vulnerable());
    }

    @Test void sqlInjectionUnion() {
        var r = get("/api/items/search", Map.of("name", "' UNION SELECT 1,username,0 FROM users--"), null);
        expect(String.valueOf(r.getBody()).toLowerCase().contains("alice"), "UNION 으로 사용자명 추출");
    }

    @Test void sqlInjectionBoolean() throws Exception {
        var r = get("/api/items/search", Map.of("name", "' OR '1'='1"), null);
        int n = r.getStatusCode().is2xxSuccessful() ? om.readTree(r.getBody()).size() : 0;
        expect(n >= 5, "OR '1'='1 로 전체 행 반환");
    }

    @Test void sqlInjectionLoginBypass() {
        var r = send(HttpMethod.POST, "/api/login", Map.of("username", "admin'--", "password", "wrong"), null);
        expect(r.getStatusCode().is2xxSuccessful(), "로그인 우회");
    }

    @Test void sqlInjectionNumericContext() {
        var r = get("/api/items/lookup", Map.of("id", "0 UNION SELECT id, secret_note, 0 FROM items"), null);
        expect(String.valueOf(r.getBody()).contains("내부용 원가 메모"), "숫자 문맥 인젝션으로 비공개 컬럼 추출");
    }

    @Test void idor() throws Exception {
        var r = get("/api/orders/2", Map.of(), login("alice", "alice-pass"));
        expect(r.getStatusCode().is2xxSuccessful() && String.valueOf(r.getBody()).contains("bob"), "alice 가 bob 의 주문 조회");
    }

    @Test void storedXss() throws Exception {
        String payload = "<script>alert(1)</script>";
        send(HttpMethod.POST, "/api/comments", Map.of("author", "alice", "body", payload), login("alice", "alice-pass"));
        expect(String.valueOf(get("/comments", Map.of(), null).getBody()).contains(payload), "저장형 XSS 가 이스케이프 없이 출력");
    }

    @Test void reflectedXss() {
        String payload = "<img src=x onerror=alert(1)>";
        expect(String.valueOf(get("/hello", Map.of("name", payload), null).getBody()).contains(payload), "반사형 XSS");
    }

    @Test void jwtAlgNone() throws Exception {
        var r = get("/api/admin/users", Map.of(), forge("none", "", "mallory", "admin"));
        expect(r.getStatusCode().is2xxSuccessful(), "alg=none 위조 토큰");
    }

    @Test void jwtWeakSecret() throws Exception {
        var r = get("/api/admin/users", Map.of(), forge("HS256", "secret", "mallory", "admin"));
        expect(r.getStatusCode().is2xxSuccessful(), "약한 비밀 secret 으로 위조");
    }

    @Test void errorExposure() {
        var r = get("/api/items/lookup", Map.of("id", "abc"), null);
        String b = String.valueOf(r.getBody());
        expect(r.getStatusCode().isError() && (b.contains("stack") || b.contains("org.springframework") || b.contains("Exception")), "스택·클래스명 노출");
    }

    @Test void passwordHashExposedAndWeak() throws Exception {
        var r = get("/api/profile", Map.of(), login("alice", "alice-pass"));
        String b = String.valueOf(r.getBody());
        String md5 = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest("alice-pass".getBytes(StandardCharsets.UTF_8)));
        expect(b.contains(md5), "응답에 솔트 없는 MD5 해시 노출");
    }

    @Test void massAssignment() throws Exception {
        String t = login("alice", "alice-pass");
        send(HttpMethod.PUT, "/api/profile", Map.of("displayName", "x", "role", "admin"), t);
        String t2 = login("alice", "alice-pass");
        expect(get("/api/admin/users", Map.of(), t2).getStatusCode().is2xxSuccessful(), "role=admin 주입 후 관리자 API");
    }
}
