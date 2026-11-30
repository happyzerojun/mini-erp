package lab;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

/**
 * [수정 버전] 프로파일 hardened. VulnController 와 URL·입력·출력 형식이 같고, 각 취약점을 아래처럼 고쳤다.
 *  V1 파라미터 바인딩 + 길이 검증 + 숫자 타입  V2 소유자 검증(없으면 404)  V3 입력 검증 + 출력 인코딩(+ CSP 헤더)  V4 StrictTokenService
 *  V5 일반화된 오류 응답(SecureErrorAdvice)  V6 BCrypt  V7 허용 필드만 받는 DTO(알 수 없는 필드는 400)  V8 응답에서 해시 제거
 */
@RestController
@Profile("hardened")
public class SecureController {
    public record ProfileUpdate(String displayName) {}

    private final JdbcTemplate jdbc;
    private final PasswordHasher hasher;
    private final TokenService tokens;
    private final boolean escape;
    private final ObjectMapper strict;

    public SecureController(JdbcTemplate jdbc, PasswordHasher hasher, TokenService tokens, ObjectMapper om, @Value("${lab.escape:true}") boolean escape) {
        this.jdbc = jdbc; this.hasher = hasher; this.tokens = tokens; this.escape = escape;
        this.strict = om.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    private String out(String s) { return escape ? HtmlUtils.htmlEscape(s) : s; }

    private TokenService.Principal principal(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) return null;
        return tokens.verify(h.substring(7)).orElse(null);
    }

    private static ResponseEntity<Map<String, String>> bad(String msg) { return ResponseEntity.badRequest().body(Map.of("error", msg)); }

    @PostMapping("/api/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String u = body.getOrDefault("username", ""), p = body.getOrDefault("password", "");
        if (u.isBlank() || u.length() > 50 || p.length() > 100) return bad("입력 형식이 올바르지 않다");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT username, role, password_hash FROM users WHERE username = ?", u);
        if (rows.isEmpty() || !hasher.matches(p, (String) rows.get(0).get("PASSWORD_HASH"))) {
            if (rows.isEmpty()) hasher.matches(p, "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5BLwcRz0ZkAlvDnXNOTGrqfDLfYBy");   // 사용자 유무에 따른 응답 시간 차이를 줄인다
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "사용자 또는 비밀번호가 틀렸다"));
        }
        return ResponseEntity.ok(Map.of("token", tokens.issue((String) rows.get(0).get("USERNAME"), (String) rows.get(0).get("ROLE"))));
    }

    @GetMapping("/api/items/search")
    public ResponseEntity<?> search(@RequestParam(defaultValue = "") String name) {
        if (name.length() > 50) return bad("검색어는 50자 이하여야 한다");
        String like = "%" + name.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return ResponseEntity.ok(jdbc.queryForList("SELECT id, name, price FROM items WHERE name LIKE ? ESCAPE '\\'", like));
    }

    @GetMapping("/api/items/lookup")
    public List<Map<String, Object>> lookup(@RequestParam long id) {
        return jdbc.queryForList("SELECT id, name, price FROM items WHERE id = ?", id);
    }

    @GetMapping("/api/orders/{id}")
    public ResponseEntity<?> order(@PathVariable long id, HttpServletRequest req) {
        TokenService.Principal p = principal(req);
        if (p == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, owner, item, amount, note FROM orders WHERE id = ? AND (owner = ? OR ? = 'admin')", id, p.username(), p.role());
        return rows.isEmpty() ? ResponseEntity.notFound().build() : ResponseEntity.ok(rows.get(0));   // 남의 주문은 403 이 아니라 404(존재 여부를 알려 주지 않는다)
    }

    @PostMapping("/api/comments")
    public ResponseEntity<?> addComment(@RequestBody Map<String, String> body) {
        String a = body.getOrDefault("author", "anonymous"), b = body.getOrDefault("body", "");
        if (a.isBlank() || a.length() > 50 || b.isBlank() || b.length() > 500) return bad("작성자는 1~50자, 내용은 1~500자여야 한다");
        jdbc.update("INSERT INTO comments (author, body) VALUES (?, ?)", a, b);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping(value = "/comments", produces = MediaType.TEXT_HTML_VALUE)
    public String comments() {
        StringBuilder sb = new StringBuilder("<html><head><meta charset=\"utf-8\"><title>댓글</title></head><body><h1>댓글</h1><ul>");
        for (Map<String, Object> r : jdbc.queryForList("SELECT author, body FROM comments ORDER BY id")) {
            sb.append("<li><b>").append(out((String) r.get("AUTHOR"))).append("</b>: ").append(out((String) r.get("BODY"))).append("</li>");
        }
        return sb.append("</ul></body></html>").toString();
    }

    @GetMapping(value = "/hello", produces = MediaType.TEXT_HTML_VALUE)
    public String hello(@RequestParam(defaultValue = "손님") String name) {
        return "<html><head><meta charset=\"utf-8\"></head><body><h1>안녕하세요, " + out(name.length() > 50 ? name.substring(0, 50) : name) + "</h1></body></html>";
    }

    @GetMapping("/api/profile")
    public ResponseEntity<?> profile(HttpServletRequest req) {
        TokenService.Principal p = principal(req);
        if (p == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        return ResponseEntity.ok(jdbc.queryForList("SELECT id, username, role, display_name FROM users WHERE username = ?", p.username()).get(0));
    }

    @PutMapping("/api/profile")
    public ResponseEntity<?> updateProfile(@RequestBody String raw, HttpServletRequest req) throws Exception {
        TokenService.Principal p = principal(req);
        if (p == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        ProfileUpdate in;
        try { in = strict.readValue(raw, ProfileUpdate.class); } catch (Exception e) { return bad("허용되지 않는 필드가 있거나 형식이 틀리다"); }
        if (in.displayName() == null || in.displayName().isBlank() || in.displayName().length() > 100) return bad("표시 이름은 1~100자여야 한다");
        jdbc.update("UPDATE users SET display_name = ? WHERE username = ?", in.displayName(), p.username());
        return ResponseEntity.ok(Map.of("username", p.username(), "displayName", in.displayName()));
    }

    @GetMapping("/api/admin/users")
    public ResponseEntity<?> adminUsers(HttpServletRequest req) {
        TokenService.Principal p = principal(req);
        if (p == null || !"admin".equals(p.role())) return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "관리자만 접근할 수 있다"));
        return ResponseEntity.ok(jdbc.queryForList("SELECT id, username, role, display_name FROM users"));
    }
}
