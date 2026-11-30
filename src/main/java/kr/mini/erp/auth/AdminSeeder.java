package kr.mini.erp.auth;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** ERP_ADMIN_PASSWORD가 있을 때만 admin 계정을 만든다. 코드에 기본 비밀번호를 두지 않는다. */
@Component
public class AdminSeeder implements ApplicationRunner {
    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final SecurityProps props;

    public AdminSeeder(AppUserRepository users, PasswordEncoder encoder, SecurityProps props) {
        this.users = users; this.encoder = encoder; this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        String pw = props.adminPassword();
        if (pw == null || pw.isBlank() || users.findByUsername("admin").isPresent()) return;
        users.save(new AppUser("admin", encoder.encode(pw), "ADMIN"));
    }
}
