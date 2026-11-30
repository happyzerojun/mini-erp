package kr.mini.erp.auth;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    long countByFamilyIdAndStatus(String familyId, String status);

    /** ACTIVE였던 행만 ROTATED로 바꾼다. 영향 행 수가 1이면 이 요청이 토큰을 먼저 쓴 것이다(경쟁 시 한 요청만 1을 받는다). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.status = 'ROTATED' where t.id = :id and t.status = 'ACTIVE'")
    int markRotatedIfActive(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken t set t.status = 'REVOKED' where t.familyId = :family and t.status <> 'REVOKED'")
    int revokeFamily(@Param("family") String family);
}
