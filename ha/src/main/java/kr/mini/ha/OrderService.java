package kr.mini.ha;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/** 주문. 재고 차감과 주문 INSERT 를 primary 에서 한 트랜잭션으로 처리한다. */
@Service
public class OrderService {
    private final JdbcTemplate write;
    private final TransactionTemplate tx;

    public OrderService(JdbcTemplate writeJdbc, TransactionTemplate writeTx) {
        this.write = writeJdbc; this.tx = writeTx;
    }

    /** @return 주문 ID, 재고 부족이면 null */
    public UUID place(long itemId, int qty) {
        return tx.execute(status -> {
            int n = write.update("update items set stock = stock - ? where id = ? and stock >= ?", qty, itemId, qty);
            if (n == 0) return null;
            UUID id = UUID.randomUUID();
            write.update("insert into orders(id, item_id, qty) values (?, ?, ?)", id, itemId, qty);
            return id;
        });
    }
}
