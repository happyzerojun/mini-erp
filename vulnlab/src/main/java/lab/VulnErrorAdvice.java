package lab;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** [V5 취약] 예외 종류, 메시지(SQL 문 포함), 스택 트레이스를 그대로 응답에 싣는다. */
@RestControllerAdvice
@Profile("vulnerable")
public class VulnErrorAdvice {
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> any(Exception e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", e.getMessage());
        m.put("exception", e.getClass().getName());
        m.put("stack", Arrays.stream(e.getStackTrace()).limit(12).map(StackTraceElement::toString).toList());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(m);
    }
}
