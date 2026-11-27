package kr.mini.erp.event;

import java.time.Instant;

/** 입출고 한 건이 확정됐다는 사실. 이벤트를 받는 쪽이 중복을 걸러낼 수 있게 eventId를 싣는다. */
public record StockMoved(String eventId, String docNo, long itemId, String type, long qty,
                         long balanceAfter, Long journalId, Instant occurredAt) {
    public static final String RECEIVED = "STOCK_RECEIVED";
    public static final String SHIPPED = "STOCK_SHIPPED";
}
