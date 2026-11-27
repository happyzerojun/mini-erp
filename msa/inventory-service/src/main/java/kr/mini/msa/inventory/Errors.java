package kr.mini.msa.inventory;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

public final class Errors {
    private Errors() {}
    public static class NotFound extends RuntimeException { public NotFound(String m) { super(m); } }
    public static class Insufficient extends RuntimeException { public Insufficient(String m) { super(m); } }

    @RestControllerAdvice
    public static class Handler {
        @ExceptionHandler(NotFound.class)
        ResponseEntity<Map<String, String>> nf(NotFound e) { return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage())); }
        @ExceptionHandler(Insufficient.class)
        ResponseEntity<Map<String, String>> ins(Insufficient e) { return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage())); }
        @ExceptionHandler(MethodArgumentNotValidException.class)
        ResponseEntity<Map<String, String>> bad(MethodArgumentNotValidException e) { return ResponseEntity.badRequest().body(Map.of("error", "입력 오류")); }
    }
}
