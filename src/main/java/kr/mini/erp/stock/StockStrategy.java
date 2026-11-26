package kr.mini.erp.stock;

public enum StockStrategy {
    /** UPDATE ... WHERE qty >= :n (기본값) */
    CONDITIONAL,
    /** @Version + 충돌 시 재시도 */
    OPTIMISTIC,
    /** SELECT ... FOR UPDATE */
    PESSIMISTIC,
    /** 읽고 검사하고 절대값으로 덮어쓰기. 비교 실험용으로만 있다. 운영 사용 금지. */
    NAIVE
}
