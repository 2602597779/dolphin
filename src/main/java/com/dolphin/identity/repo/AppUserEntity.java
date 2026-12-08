package com.dolphin.identity.repo;

import com.dolphin.identity.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 运营人员实体(表 app_user)。凭证只存 SHA-256 哈希,不存明文;
 * 角色为固定枚举,权限矩阵见 {@code PermissionMatrix}。
 */
@Entity
@Table(name = "app_user")
public class AppUserEntity {

    @Id
    @Column(name = "id", nullable = false, length = 64)
    private String id;

    @Column(name = "username", nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "display_name", nullable = false, length = 128)
    private String displayName;

    @Column(name = "api_key_hash", nullable = false, unique = true, length = 128)
    private String apiKeyHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_name", nullable = false, length = 32)
    private Role role;

    @Column(name = "team_id", length = 64)
    private String teamId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AppUserEntity() {
    }

    public AppUserEntity(String id, String username, String displayName, String apiKeyHash,
                         Role role, String teamId, boolean enabled, Instant createdAt) {
        this.id = id;
        this.username = username;
        this.displayName = displayName;
        this.apiKeyHash = apiKeyHash;
        this.role = role;
        this.teamId = teamId;
        this.enabled = enabled;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getApiKeyHash() {
        return apiKeyHash;
    }

    public Role getRole() {
        return role;
    }

    public String getTeamId() {
        return teamId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
