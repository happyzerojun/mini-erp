package kr.mini.erp.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("미니 ERP API (가상 데이터 학습용)").version("0.1.0")
                .description("재고 동시성 3방식, 복식부기 전표, 월 마감, 감사 로그. 상용 ERP가 아닙니다."));
    }
}
