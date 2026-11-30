package kr.mini.erp.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * jwtSecret이 비어 있으면 기동할 때마다 무작위 키를 만든다(재기동하면 발급한 액세스 토큰이 모두 무효).
 * 여러 인스턴스로 띄울 때는 ERP_JWT_SECRET을 32바이트 이상으로 반드시 지정한다.
 */
@ConfigurationProperties(prefix = "erp.security")
public record SecurityProps(String jwtSecret, Duration accessTtl, Duration refreshTtl, String adminPassword) {
    public SecurityProps {
        if (accessTtl == null) accessTtl = Duration.ofMinutes(15);
        if (refreshTtl == null) refreshTtl = Duration.ofDays(14);
    }
}
