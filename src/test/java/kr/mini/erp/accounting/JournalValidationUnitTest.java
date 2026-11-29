package kr.mini.erp.accounting;

import static kr.mini.erp.accounting.JournalService.LineCmd.cr;
import static kr.mini.erp.accounting.JournalService.LineCmd.dr;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import kr.mini.erp.accounting.JournalService.LineCmd;
import kr.mini.erp.common.ErpExceptions.UnbalancedJournalException;
import org.junit.jupiter.api.Test;

/** 스프링 컨텍스트와 DB 없이 도는 순수 단위 테스트. 전표 검증 규칙만 본다. */
class JournalValidationUnitTest {
    @Test
    void 차변합과_대변합이_같으면_통과한다() {
        assertThatCode(() -> JournalService.validateBalanced(List.of(dr("1100", 500), cr("2100", 500)))).doesNotThrowAnyException();
        assertThatCode(() -> JournalService.validateBalanced(List.of(dr("1200", 300), dr("5100", 200), cr("4100", 300), cr("1100", 200)))).doesNotThrowAnyException();
    }

    @Test
    void 차대가_다르면_양쪽_합계를_사유에_담아_거부한다() {
        assertThatThrownBy(() -> JournalService.validateBalanced(List.of(dr("1100", 500), cr("2100", 499))))
                .isInstanceOf(UnbalancedJournalException.class).hasMessageContaining("500").hasMessageContaining("499");
    }

    @Test
    void 라인이_2개_미만이면_거부한다() {
        assertThatThrownBy(() -> JournalService.validateBalanced(List.of(dr("1100", 0)))).isInstanceOf(UnbalancedJournalException.class);
        assertThatThrownBy(() -> JournalService.validateBalanced(null)).isInstanceOf(UnbalancedJournalException.class);
    }

    @Test
    void 음수_금액과_양쪽_동시_입력과_양쪽_0은_거부한다() {
        assertThatThrownBy(() -> JournalService.validateBalanced(List.of(new LineCmd("1100", -5, 0), cr("2100", 5)))).hasMessageContaining("음수");
        assertThatThrownBy(() -> JournalService.validateBalanced(List.of(new LineCmd("1100", 5, 5), cr("2100", 5)))).hasMessageContaining("하나만");
        assertThatThrownBy(() -> JournalService.validateBalanced(List.of(new LineCmd("1100", 0, 0), cr("2100", 5)))).hasMessageContaining("하나만");
    }
}
