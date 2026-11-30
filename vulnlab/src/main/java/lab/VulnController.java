package lab;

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

/**
 * [의도적으로 취약] 프로파일 vulnerable 에서만 뜬다. 아래 각 항목이 진단 대상이다.
 *  V1 SQL 인젝션(search, lookup, login)  V2 IDOR(orders)  V3 저장형·반사형 XSS(comments, hello)  V4 약한 JWT(login, 토큰 검증)
 *  V5 과도한 오류 노출(VulnErrorAdvice)  V6 약한 비밀번호 해시(Md5Hasher)  V7 마스 어사인먼트(profile)  V8 민감정보 과다 노출(profile GET)
 */
@RestController
@Profile("vulnerable")
public class VulnController {
    private final JdbcTemplate jdbc;
    private final PasswordHasher hasher;
    private final TokenService tokens;
    private final ObjectMapper om;
    private final boolean naive;

    public VulnController(JdbcTemplate jdbc, PasswordHasher hasher, TokenService tokens, ObjectMapper om, @Value("${lab.naive-sanitize:false}") boolean naive) {
        this.jdbc = jdbc; this.hasher = hasher; this.tokens = tokens; this.om = om; this.naive = naive;
    }

    /** 망가뜨리기 1 용 "블랙리스트 수정": 작은따옴표·세미콜론·주석을 지우고 union 을 한 번 지운다(대소문자 구분). */
    private String sanitize(String s) {
        if (!naive) return s;
        return s.replace("'", "").replace(";", "").replace("--", "").replace("union", "").replace("UNION", "");
    }

    private TokenService.Principal principal(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) return null;
        return tokens.verify(h.substring(7)).orElse(null);
    }

    @PostMapping("/api/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String u = sanitize(body.getOrDefault("username", ""));
        String p = body.getOrDefault("password", "");
        String sql = "SELECT username, role FROM users WHERE username='" + u + "' AND password_hash='" + hasher.hash(p) + "'";   // [V1][V6]
        List<Map<String, Object>> rows = jdbc.queryForList(sql);
        if (rows.isEmpty()) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "사용자 또는 비밀번호가 틀렸다: " + u));
        return ResponseEntity.ok(Map.of("token", tokens.issue((String) rows.get(0).get("USERNAME"), (String) rows.get(0).get("ROLE"))));
    }

    @GetMapping("/api/items/search")
    public List<Map<String, Object>> search(@RequestParam(defaultValue = "") String name) {
        return jdbc.queryForList("SELECT id, name, price FROM items WHERE name LIKE '%" + sanitize(name) + "%'");   // [V1] 문자열 결합
    }

    @GetMapping("/api/items/lookup")
    public List<Map<String, Object>> lookup(@RequestParam String id) {
        return jdbc.queryForList("SELECT id, name, price FROM items WHERE id = " + sanitize(id));   // [V1] 숫자 문맥: 따옴표 없이도 주입된다
    }

    @GetMapping("/api/orders/{id}")
    public ResponseEntity<?> order(@PathVariable long id, HttpServletRequest req) {
        if (principal(req) == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, owner, item, amount, note FROM orders WHERE id = ?", id);   // [V2] 소유자 확인 없음
        return rows.isEmpty() ? ResponseEntity.notFound().build() : ResponseEntity.ok(rows.get(0));
    }

    @PostMapping("/api/comments")
    public Map<String, Object> addComment(@RequestBody Map<String, String> body) {
        jdbc.update("INSERT INTO comments (author, body) VALUES (?, ?)", body.getOrDefault("author", "anonymous"), body.getOrDefault("body", ""));   // [V3] 입력 검증·정제 없음
        return Map.of("ok", true);
    }

    @GetMapping(value = "/comments", produces = MediaType.TEXT_HTML_VALUE)
    public String comments() {
        StringBuilder sb = new StringBuilder("<html><head><title>댓글</title></head><body><h1>댓글</h1><ul>");
        for (Map<String, Object> r : jdbc.queryForList("SELECT author, body FROM comments ORDER BY id")) {
            sb.append("<li><b>").append(r.get("AUTHOR")).append("</b>: ").append(r.get("BODY")).append("</li>");   // [V3] 출력 인코딩 없음
        }
        return sb.append("</ul></body></html>").toString();
    }

    @GetMapping(value = "/hello", produces = MediaType.TEXT_HTML_VALUE)
    public String hello(@RequestParam(defaultValue = "손님") String name) {
        return "<html><body><h1>안녕하세요, " + name + "</h1></body></html>";   // [V3] 반사형 XSS
    }

    @GetMapping("/api/profile")
    public ResponseEntity<?> profile(HttpServletRequest req) {
        TokenService.Principal p = principal(req);
        if (p == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        return ResponseEntity.ok(jdbc.queryForList("SELECT * FROM users WHERE username = ?", p.username()).get(0));   // [V8] password_hash 까지 반환
    }

    @PutMapping("/api/profile")
    public ResponseEntity<?> updateProfile(@RequestBody String raw, HttpServletRequest req) throws Exception {
        TokenService.Principal p = principal(req);
        if (p == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "인증이 필요하다"));
        Map<String, Object> row = jdbc.queryForList("SELECT * FROM users WHERE username = ?", p.username()).get(0);
        UserEntity u = new UserEntity();
        u.setId(((Number) row.get("ID")).longValue()); u.setUsername((String) row.get("USERNAME")); u.setPasswordHash((String) row.get("PASSWORD_HASH"));
        u.setRole((String) row.get("ROLE")); u.setDisplayName((String) row.get("DISPLAY_NAME"));
        om.readerForUpdating(u).readValue(raw);   // [V7] 본문의 모든 필드를 엔티티에 덮어쓴다(role, passwordHash 포함)
        jdbc.update("UPDATE users SET password_hash=?, role=?, display_name=? WHERE id=?", u.getPasswordHash(), u.getRole(), u.getDisplayName(), u.getId());
        return ResponseEntity.ok(Map.of("username", u.getUsername(), "role", u.getRole(), "displayName", u.getDisplayName()));
    }

    @GetMapping("/api/admin/users")
    public ResponseEntity<?> adminUsers(HttpServletRequest req) {
        TokenService.Principal p = principal(req);
        if (p == null || !"admin".equals(p.role())) return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "관리자만 접근할 수 있다"));
        return ResponseEntity.ok(jdbc.queryForList("SELECT id, username, role, display_name FROM users"));
    }
}
