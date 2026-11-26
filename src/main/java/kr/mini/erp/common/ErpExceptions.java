package kr.mini.erp.common;

/** 업무 예외 모음. HTTP 상태 매핑은 ApiExceptionHandler. */
public final class ErpExceptions {
    private ErpExceptions() {}

    public static class InsufficientStockException extends RuntimeException {
        public InsufficientStockException(long itemId, long have, long want) {
            super("재고 부족: itemId=" + itemId + ", 현재고=" + have + ", 요청=" + want);
        }
    }

    public static class PeriodClosedException extends RuntimeException {
        public PeriodClosedException(String ym) { super("마감된 기간입니다: " + ym); }
    }

    public static class UnbalancedJournalException extends RuntimeException {
        public UnbalancedJournalException(String msg) { super(msg); }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String msg) { super(msg); }
    }

    public static class ConflictException extends RuntimeException {
        public ConflictException(String msg) { super(msg); }
    }
}
