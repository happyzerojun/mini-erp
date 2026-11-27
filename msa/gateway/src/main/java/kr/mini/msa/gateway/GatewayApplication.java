package kr.mini.msa.gateway;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
public class GatewayApplication {
    public static void main(String[] args) { SpringApplication.run(GatewayApplication.class, args); }

    /** 회계 서비스 호출이 타임아웃·서킷 오픈이면 빠르게 이 응답을 돌려준다. */
    @RequestMapping("/fallback/accounting")
    public ResponseEntity<Map<String, String>> accountingFallback() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "회계 서비스 응답 없음(타임아웃 또는 서킷 오픈)"));
    }
}
