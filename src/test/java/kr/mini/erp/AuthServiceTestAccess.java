package kr.mini.erp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** 테스트에서 토큰 해시를 다시 계산한다(운영 코드의 hash와 같은 SHA-256 hex). */
final class AuthServiceTestAccess {
    private AuthServiceTestAccess() {}

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
