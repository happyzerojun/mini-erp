package lab;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 가상 데이터. 비밀번호는 실습용 값이고 활성 프로파일의 해시 방식으로 저장한다. */
@Component
public class Seeder implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    private final PasswordHasher hasher;

    public Seeder(JdbcTemplate jdbc, PasswordHasher hasher) { this.jdbc = jdbc; this.hasher = hasher; }

    @Override
    public void run(String... args) {
        jdbc.update("INSERT INTO users (username, password_hash, role, display_name) VALUES (?,?,?,?)", "alice", hasher.hash("alice-pass"), "user", "앨리스");
        jdbc.update("INSERT INTO users (username, password_hash, role, display_name) VALUES (?,?,?,?)", "bob", hasher.hash("bob-pass"), "user", "밥");
        jdbc.update("INSERT INTO users (username, password_hash, role, display_name) VALUES (?,?,?,?)", "admin", hasher.hash("admin-pass"), "admin", "관리자");
        String[][] items = {{"볼트 M8", "120", "내부용 원가 메모 1"}, {"너트 M8", "80", "내부용 원가 메모 2"}, {"베어링 6204", "4500", "내부용 원가 메모 3"}, {"센서 A", "15000", "내부용 원가 메모 4"}, {"케이블 2m", "2000", "내부용 원가 메모 5"}};
        for (String[] i : items) jdbc.update("INSERT INTO items (name, price, secret_note) VALUES (?,?,?)", i[0], Long.parseLong(i[1]), i[2]);
        jdbc.update("INSERT INTO orders (owner, item, amount, note) VALUES (?,?,?,?)", "alice", "노트북", 1_200_000L, "alice 의 주문 메모");
        jdbc.update("INSERT INTO orders (owner, item, amount, note) VALUES (?,?,?,?)", "bob", "모니터", 300_000L, "bob 의 비공개 메모: 배송지는 가상 주소 B");
        jdbc.update("INSERT INTO orders (owner, item, amount, note) VALUES (?,?,?,?)", "admin", "서버", 9_000_000L, "관리자 내부 메모");
        jdbc.update("INSERT INTO comments (author, body) VALUES (?,?)", "alice", "첫 댓글입니다");
    }
}
