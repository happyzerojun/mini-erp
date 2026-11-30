package lab;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** [취약] 솔트 없는 MD5: 같은 비밀번호는 같은 해시이고 레인보 테이블·GPU 로 빠르게 깨진다. */
@Component
@Profile("vulnerable")
public class Md5Hasher implements PasswordHasher {
    @Override public String hash(String raw) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(raw.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    @Override public boolean matches(String raw, String stored) { return hash(raw).equals(stored); }
}
