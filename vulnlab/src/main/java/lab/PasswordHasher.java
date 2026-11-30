package lab;

public interface PasswordHasher {
    String hash(String raw);
    boolean matches(String raw, String stored);
}
