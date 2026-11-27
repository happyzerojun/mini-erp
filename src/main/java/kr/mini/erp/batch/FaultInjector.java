package kr.mini.erp.batch;

import org.springframework.stereotype.Component;

/** 재시작 실험용. 지정한 품목 id를 처리할 때 한 번 예외를 던진다. 운영에서는 항상 null. */
@Component
public class FaultInjector {
    private volatile Long failAtItemId;

    public void failAt(Long itemId) { this.failAtItemId = itemId; }
    public void clear() { this.failAtItemId = null; }

    public void check(long itemId) {
        Long f = failAtItemId;
        if (f != null && f == itemId) throw new IllegalStateException("주입된 장애: item " + itemId);
    }
}
