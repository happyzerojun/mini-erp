package lab;

import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** [수정] BCrypt(솔트 내장, 비용 10). */
@Component
@Profile("hardened")
public class BcryptHasher implements PasswordHasher {
    private final BCryptPasswordEncoder enc = new BCryptPasswordEncoder(10);
    @Override public String hash(String raw) { return enc.encode(raw); }
    @Override public boolean matches(String raw, String stored) { return enc.matches(raw, stored); }
}
