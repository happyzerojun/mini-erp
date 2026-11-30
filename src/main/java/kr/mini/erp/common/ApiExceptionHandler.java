package kr.mini.erp.common;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import kr.mini.erp.common.ErpExceptions.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** DB 연결 불가·일시 오류. 예전에는 /error 로 넘어가 보안 설정에 막혀 클라이언트에 403 으로 보였다. 로그는 요청 스레드에서 남겨 traceId 가 붙는다. */
    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class, TransientDataAccessException.class})
    ResponseEntity<Map<String, String>> dbUnavailable(Exception e) {
        log.error("DB 사용 불가: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "데이터베이스를 일시적으로 사용할 수 없다"));
    }

    @ExceptionHandler(InsufficientStockException.class)
    ResponseEntity<Map<String, String>> stock(InsufficientStockException e) { return body(HttpStatus.CONFLICT, e); }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<Map<String, String>> conflict(ConflictException e) { return body(HttpStatus.CONFLICT, e); }

    @ExceptionHandler(PeriodClosedException.class)
    ResponseEntity<Map<String, String>> closed(PeriodClosedException e) { return body(HttpStatus.LOCKED, e); }

    @ExceptionHandler(UnbalancedJournalException.class)
    ResponseEntity<Map<String, String>> unbalanced(UnbalancedJournalException e) { return body(HttpStatus.UNPROCESSABLE_ENTITY, e); }

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<Map<String, String>> notFound(NotFoundException e) { return body(HttpStatus.NOT_FOUND, e); }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "입력값 오류: " + e.getBindingResult().getAllErrors().get(0).getDefaultMessage()));
    }

    private ResponseEntity<Map<String, String>> body(HttpStatus s, RuntimeException e) {
        return ResponseEntity.status(s).body(Map.of("error", e.getMessage()));
    }
}
