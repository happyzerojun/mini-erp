package lab;

import java.util.Optional;

public interface TokenService {
    record Principal(String username, String role) {}
    String issue(String username, String role);
    Optional<Principal> verify(String token);
}
