package kr.mini.erp.common;

import java.util.Map;
import kr.mini.erp.common.ErpExceptions.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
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
