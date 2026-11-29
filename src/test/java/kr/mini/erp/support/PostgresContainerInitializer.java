package kr.mini.erp.support;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * -Derp.db=pg 로 실행하면 PostgreSQL 16 컨테이너를 JVM당 한 번 띄우고, 스프링 컨텍스트가 그 컨테이너를 보게 한다.
 * 속성을 주지 않으면 아무것도 하지 않아 기존대로 H2 인메모리로 돈다.
 * 컨테이너는 정지하지 않는다. 테스트 JVM이 끝나면 Testcontainers의 Ryuk이 정리한다.
 */
public class PostgresContainerInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    private static PostgreSQLContainer<?> pg;

    private static synchronized PostgreSQLContainer<?> container() {
        if (pg == null) {
            pg = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16"))
                    .withDatabaseName("erp").withUsername("erp").withPassword("erp");
            pg.start();
        }
        return pg;
    }

    @Override
    public void initialize(ConfigurableApplicationContext ctx) {
        if (!"pg".equals(System.getProperty("erp.db"))) return;
        PostgreSQLContainer<?> c = container();
        ctx.getEnvironment().addActiveProfile("postgres");
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(ctx,
                "spring.datasource.url=" + c.getJdbcUrl(),
                "spring.datasource.username=" + c.getUsername(),
                "spring.datasource.password=" + c.getPassword(),
                "spring.jpa.hibernate.ddl-auto=create");
    }
}
