package kr.mini.erp.loadtest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 부하 시험 전용: 커넥션을 지정한 시간만큼 쥐고 있는 "느린 쿼리"를 흉내 낸다. 설정(erp.loadtest.enabled=true)이 있을 때만 뜬다.
 * pg_sleep 은 DB CPU 를 쓰지 않고 커넥션만 점유하므로, 풀이 막히는 영향만 본다(실제 느린 쿼리의 CPU 부담은 흉내 내지 않는다).
 */
@RestController
@RequestMapping("/api/reports")
@ConditionalOnProperty(name = "erp.loadtest.enabled", havingValue = "true")
public class LoadTestController {
    private final JdbcTemplate jdbc;

    public LoadTestController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping("/slow")
    @Transactional(readOnly = true)
    public String slow(@RequestParam(defaultValue = "500") int ms) {
        jdbc.queryForObject("select pg_sleep(?)::text", String.class, Math.min(Math.max(ms, 0), 10000) / 1000.0);
        return "ok";
    }
}
