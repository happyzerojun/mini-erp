package lab;

import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** [V5 수정] 클라이언트에는 일반 메시지와 추적 ID 만 주고, 상세는 서버 로그에만 남긴다. */
@RestControllerAdvice
@Profile("hardened")
public class SecureErrorAdvice {
    private static final Logger log = LoggerFactory.getLogger(SecureErrorAdvice.class);

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> badArg(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "요청 값의 형식이 올바르지 않다"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "요청 본문을 읽을 수 없다"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, String>> notFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "찾을 수 없다"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> any(Exception e) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        log.error("처리되지 않은 오류 id={}", id, e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", "서버 오류가 발생했다", "id", id));
    }
}
