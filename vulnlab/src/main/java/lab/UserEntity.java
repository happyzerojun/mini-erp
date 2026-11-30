package lab;

/** 사용자 행 전체를 담는 객체. [취약 버전] 요청 본문을 이 객체에 그대로 바인딩하면 role 까지 바뀐다(마스 어사인먼트). */
public class UserEntity {
    private Long id;
    private String username;
    private String passwordHash;
    private String role;
    private String displayName;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
}
