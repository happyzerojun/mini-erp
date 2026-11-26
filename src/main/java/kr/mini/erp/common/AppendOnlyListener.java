package kr.mini.erp.common;

import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;

/** 전표·수불·감사 로그는 INSERT만 허용한다. JPA로 고치거나 지우려 하면 flush에서 막는다(정정은 역분개 전표로). */
public class AppendOnlyListener {
    @PreUpdate
    void onUpdate(Object entity) {
        throw new IllegalStateException(entity.getClass().getSimpleName() + "은(는) 수정할 수 없습니다(INSERT 전용)");
    }

    @PreRemove
    void onRemove(Object entity) {
        throw new IllegalStateException(entity.getClass().getSimpleName() + "은(는) 삭제할 수 없습니다(INSERT 전용)");
    }
}
