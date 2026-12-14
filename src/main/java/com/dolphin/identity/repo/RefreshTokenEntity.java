package com.dolphin.identity.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 刷新令牌实体(表 refresh_token):只存 SHA-256 哈希,支持轮换撤销与空闲超时。 */
@Entity
@Table(name = "refresh_token")
public class RefreshTokenEntity {

    @Id
    @Column(name = "id", nullable = false, length = 64)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 128)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "idle_timeout_seconds", nullable = false)
    private long idleTimeoutSeconds;

    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt;

    @Column(name = "remember_me", nullable = false)
    private boolean rememberMe;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected RefreshTokenEntity() {
    }

    public RefreshTokenEntity(String id, String userId, String tokenHash, Instant expiresAt,
                              long idleTimeoutSeconds, Instant lastUsedAt, boolean rememberMe,
                              Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.idleTimeoutSeconds = idleTimeoutSeconds;
        this.lastUsedAt = lastUsedAt;
        this.rememberMe = rememberMe;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public long getIdleTimeoutSeconds() {
        return idleTimeoutSeconds;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public boolean isRememberMe() {
        return rememberMe;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
