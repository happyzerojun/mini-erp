package lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * [취약] 직접 만든 JWT 처리. (1) 비밀이 "secret" 이라 사전 공격으로 바로 나온다. (2) 헤더의 alg 를 믿어서 "none" 이면 서명 검사를 건너뛴다.
 * (3) 만료(exp)를 검사하지 않는다.
 */
@Component
@Profile("vulnerable")
public class WeakTokenService implements TokenService {
    private static final String SECRET = "secret";
    private final ObjectMapper om = new ObjectMapper();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    @Override public String issue(String username, String role) {
        String h = B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String p = B64.encodeToString(("{\"sub\":\"" + username + "\",\"role\":\"" + role + "\"}").getBytes(StandardCharsets.UTF_8));
        return h + "." + p + "." + sign(h + "." + p);
    }

    @Override public Optional<Principal> verify(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            JsonNode header = om.readTree(Base64.getUrlDecoder().decode(parts[0]));
            JsonNode payload = om.readTree(Base64.getUrlDecoder().decode(parts[1]));
            String alg = header.path("alg").asText();
            if (!alg.equalsIgnoreCase("none")) {                      // [취약] alg=none 이면 서명을 검사하지 않는다
                if (!MessageDigest.isEqual(sign(parts[0] + "." + parts[1]).getBytes(), parts[2].getBytes())) return Optional.empty();
            }
            return Optional.of(new Principal(payload.path("sub").asText(), payload.path("role").asText("user")));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return B64.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
