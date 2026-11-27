package kr.mini.msa.common;

import java.time.Instant;
import java.time.LocalDate;

/** 서비스 사이의 계약. 두 서비스가 이 클래스를 공유한다(공유 라이브러리 방식, 대가는 README 참고). */
public final class Events {
    private Events() {}

    public static final String STOCK_TOPIC = "msa.stock.events";
    public static final String JOURNAL_TOPIC = "msa.journal.events";

    /** 재고 서비스가 확정한 입출고. amount = 입고 매입액 또는 출고 매출액, cost = 출고 매출원가(입고는 0). */
    public record StockMoved(String eventId, String docNo, long itemId, String type, long qty,
                             long amount, long cost, LocalDate date, Instant occurredAt) {}

    /** 회계 서비스가 전표를 못 만들어 거절했다는 알림. 재고 서비스가 보상한다. */
    public record JournalRejected(String eventId, String docNo, long itemId, String type, long qty, String reason) {}
}
