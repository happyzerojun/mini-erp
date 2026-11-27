package kr.mini.msa.accounting;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "kr.mini.msa")
@EntityScan("kr.mini.msa")
@EnableJpaRepositories("kr.mini.msa")
public class AccountingApplication {
    public static void main(String[] args) { SpringApplication.run(AccountingApplication.class, args); }
}
