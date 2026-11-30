package kr.mini.erp.auth;

import jakarta.persistence.*;
import java.time.Instant;

/** 리프레시 토큰 한 장. 원문은 저장하지 않고 SHA-256 해시만 둔다. 같은 로그인에서 나온 토큰은 familyId로 묶는다. */
@Entity
@Table(name = "refresh_token",
        uniqueConstraints = @UniqueConstraint(columnNames = "tokenHash"),
        indexes = @Index(name = "ix_refresh_family", columnList = "familyId"))
public class RefreshToken {
    public static final String ACTIVE = "ACTIVE";
    public static final String ROTATED = "ROTATED";
    public static final String REVOKED = "REVOKED";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 36)
    private String familyId;
    @Column(nullable = false)
    private Long userId;
    @Column(nullable = false, length = 64)
    private String tokenHash;
    @Column(nullable = false, length = 10)
    private String status = ACTIVE;
    @Column(nullable = false)
    private Instant expiresAt;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected RefreshToken() {}

    public RefreshToken(String familyId, Long userId, String tokenHash, Instant expiresAt) {
        this.familyId = familyId; this.userId = userId; this.tokenHash = tokenHash; this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public String getFamilyId() { return familyId; }
    public Long getUserId() { return userId; }
    public String getTokenHash() { return tokenHash; }
    public String getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
}
