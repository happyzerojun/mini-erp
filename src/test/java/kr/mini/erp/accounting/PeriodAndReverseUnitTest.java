package kr.mini.erp.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import kr.mini.erp.audit.AuditService;
import kr.mini.erp.common.ErpExceptions.ConflictException;
import kr.mini.erp.common.ErpExceptions.NotFoundException;
import kr.mini.erp.common.ErpExceptions.PeriodClosedException;
import kr.mini.erp.master.AccountRepository;
import org.junit.jupiter.api.Test;

/** Mockito로 저장소를 대체한 단위 테스트. DB·스프링 없이 마감 규칙과 역분개 중복 방지를 본다. */
class PeriodAndReverseUnitTest {
    AccountingPeriodRepository periodRepo = mock(AccountingPeriodRepository.class);
    AuditService audit = mock(AuditService.class);
    PeriodService periods = new PeriodService(periodRepo, audit);

    @Test
    void 기간_행이_없거나_열려_있으면_쓰기가_가능하다() {
        when(periodRepo.findByYm("2026-11")).thenReturn(Optional.empty());
        when(periodRepo.findByYm("2026-12")).thenReturn(Optional.of(new AccountingPeriod("2026-12")));
        assertThatCode(() -> periods.requireOpen(LocalDate.of(2026, 11, 10))).doesNotThrowAnyException();
        assertThatCode(() -> periods.requireOpen(LocalDate.of(2026, 12, 3))).doesNotThrowAnyException();
    }

    @Test
    void 마감된_달에는_PeriodClosedException() {
        AccountingPeriod closed = new AccountingPeriod("2026-11");
        closed.close("park");
        when(periodRepo.findByYm("2026-11")).thenReturn(Optional.of(closed));
        assertThatThrownBy(() -> periods.requireOpen(LocalDate.of(2026, 11, 30))).isInstanceOf(PeriodClosedException.class);
    }

    @Test
    void 행이_없는_달을_마감하면_행을_만들고_감사_로그를_남긴다() {
        when(periodRepo.findByYmForUpdate("2026-11")).thenReturn(Optional.empty());
        when(periodRepo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        AccountingPeriod p = periods.close("2026-11");
        assertThat(p.getStatus()).isEqualTo(AccountingPeriod.Status.CLOSED);
        verify(audit).record("PERIOD_CLOSE", "PERIOD", "2026-11", "OPEN", "CLOSED");
    }

    @Test
    void 이미_마감한_달을_다시_마감하면_충돌이고_감사_로그는_남기지_않는다() {
        AccountingPeriod closed = new AccountingPeriod("2026-11");
        closed.close("park");
        when(periodRepo.findByYmForUpdate("2026-11")).thenReturn(Optional.of(closed));
        assertThatThrownBy(() -> periods.close("2026-11")).isInstanceOf(ConflictException.class);
        verify(audit, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void 잘못된_연월_형식은_저장소를_건드리기_전에_거부한다() {
        assertThatThrownBy(() -> periods.close("2026-13")).isInstanceOf(java.time.format.DateTimeParseException.class);
        verify(periodRepo, never()).findByYmForUpdate(any());
    }

    @Test
    void 역분개는_없는_전표_404_이미_역분개된_전표_409() {
        JournalEntryRepository entries = mock(JournalEntryRepository.class);
        JournalService journals = new JournalService(entries, mock(AccountRepository.class), periods, audit);
        when(entries.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> journals.reverse(9L, LocalDate.of(2026, 12, 1))).isInstanceOf(NotFoundException.class);

        JournalEntry orig = mock(JournalEntry.class);
        when(entries.findById(1L)).thenReturn(Optional.of(orig));
        when(entries.findByReversesId(1L)).thenReturn(Optional.of(mock(JournalEntry.class)));
        assertThatThrownBy(() -> journals.reverse(1L, LocalDate.of(2026, 12, 1))).isInstanceOf(ConflictException.class);
        verify(entries, never()).save(any());
    }
}
