package kr.mini.erp.master;

import kr.mini.erp.master.Account.Type;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 최소 계정과목. 실제 ERP의 계정 체계가 아니라 이 프로젝트의 흐름에 필요한 5개만 둔다. */
@Component
public class AccountSeeder implements ApplicationRunner {
    public static final String INVENTORY = "1100";
    public static final String RECEIVABLE = "1200";
    public static final String PAYABLE = "2100";
    public static final String REVENUE = "4100";
    public static final String COGS = "5100";

    private final AccountRepository repo;

    public AccountSeeder(AccountRepository repo) { this.repo = repo; }

    @Override
    public void run(ApplicationArguments args) {
        seed(INVENTORY, "재고자산", Type.ASSET);
        seed(RECEIVABLE, "매출채권", Type.ASSET);
        seed(PAYABLE, "매입채무", Type.LIABILITY);
        seed(REVENUE, "매출", Type.REVENUE);
        seed(COGS, "매출원가", Type.EXPENSE);
    }

    private void seed(String code, String name, Type type) {
        if (repo.findByCode(code).isEmpty()) repo.save(new Account(code, name, type));
    }
}
