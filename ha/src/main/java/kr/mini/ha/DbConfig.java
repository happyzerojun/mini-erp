package kr.mini.ha;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

/** 쓰기와 읽기 DataSource 를 따로 둔다. 둘 다 호스트 목록을 가진 JDBC URL 이다. */
@Configuration
public class DbConfig {

    private static HikariDataSource pool(String name, String url, String user, String pw, int size) {
        HikariConfig c = new HikariConfig();
        c.setPoolName(name);
        c.setJdbcUrl(url);
        c.setUsername(user);
        c.setPassword(pw);
        c.setMaximumPoolSize(size);
        c.setMinimumIdle(2);
        c.setConnectionTimeout(Long.parseLong(System.getenv().getOrDefault("CONN_TIMEOUT_MS", "3000"))); // 풀에서 연결을 못 얻으면 이 시간 뒤 실패
        c.setValidationTimeout(1000);
        c.setMaxLifetime(600_000);
        c.setInitializationFailTimeout(-1); // DB 가 늦게 떠도 앱은 뜬다
        return new HikariDataSource(c);
    }

    @Bean @Primary
    DataSource writeDs(@Value("${ha.db.write-url}") String url, @Value("${ha.db.user}") String u,
                       @Value("${ha.db.password}") String p, @Value("${ha.db.write-pool}") int size) {
        return pool("write", url, u, p, size);
    }

    @Bean
    DataSource readDs(@Value("${ha.db.read-url}") String url, @Value("${ha.db.user}") String u,
                      @Value("${ha.db.password}") String p, @Value("${ha.db.read-pool}") int size) {
        return pool("read", url, u, p, size);
    }

    @Bean @Primary
    JdbcTemplate writeJdbc(@Qualifier("writeDs") DataSource ds) { return new JdbcTemplate(ds); }

    @Bean
    JdbcTemplate readJdbc(@Qualifier("readDs") DataSource ds) { return new JdbcTemplate(ds); }

    @Bean
    TransactionTemplate writeTx(@Qualifier("writeDs") DataSource ds) {
        return new TransactionTemplate(new DataSourceTransactionManager(ds));
    }
}
