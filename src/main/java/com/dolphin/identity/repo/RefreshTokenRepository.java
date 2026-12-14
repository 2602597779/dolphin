package com.dolphin.identity.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, String> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    /** 禁用账号/登出全部设备时批量撤销该用户所有未撤销令牌 */
    @Modifying
    @Query("update RefreshTokenEntity t set t.revokedAt = :now"
            + " where t.userId = :userId and t.revokedAt is null")
    int revokeAllByUserId(@Param("userId") String userId, @Param("now") Instant now);
}
