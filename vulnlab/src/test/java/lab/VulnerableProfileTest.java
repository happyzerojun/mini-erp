package lab;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 기준선: 취약 프로파일에서는 공격이 전부 성공해야 한다. 이 테스트가 통과해야 아래 하드닝 테스트가 "막았다"는 의미를 가진다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.datasource.url=jdbc:h2:mem:vuln;DB_CLOSE_DELAY=-1")
@ActiveProfiles("vulnerable")
class VulnerableProfileTest extends AttackSuite {
    @Override boolean vulnerable() { return true; }
}
