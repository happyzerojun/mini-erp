package kr.mini.erp.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import kr.mini.erp.auth.AuthService.AuthException;
import kr.mini.erp.auth.AuthService.TokenPair;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class AuthController {
    public record LoginReq(@NotBlank String username, @NotBlank String password) {}
    public record RefreshReq(@NotBlank String refreshToken) {}

    private final AuthService auth;

    public AuthController(AuthService auth) { this.auth = auth; }

    @PostMapping("/login")
    public TokenPair login(@Valid @RequestBody LoginReq r) { return auth.login(r.username(), r.password()); }

    @PostMapping("/refresh")
    public TokenPair refresh(@Valid @RequestBody RefreshReq r) { return auth.refresh(r.refreshToken()); }

    @PostMapping("/logout")
    public Map<String, String> logout(@Valid @RequestBody RefreshReq r) {
        auth.logout(r.refreshToken());
        return Map.of("status", "ok");
    }

    @ExceptionHandler(AuthException.class)
    ResponseEntity<Map<String, String>> unauthorized(AuthException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", e.getMessage()));
    }
}
