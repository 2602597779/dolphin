package com.dolphin.sla.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * SLA 策略实体(表 sla_policy):按「租户 + 优先级」覆盖全局时限。
 *
 * <p>{@code scopeKey='*'} 表示全局默认策略;租户行优先于全局行。
 * 未命中任何策略时回退 {@code dolphin.sla.*} 配置,保证存量部署零配置可用。
 */
@Entity
@Table(name = "sla_policy",
        uniqueConstraints = @UniqueConstraint(name = "uk_sla_policy_scope_priority",
                columnNames = {"scope_key", "priority"}))
public class SlaPolicyEntity {

    /** 全局默认策略的 scope 键 */
    public static final String GLOBAL_SCOPE = "*";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scope_key", nullable = false, length = 64)
    private String scopeKey;

    @Column(name = "priority", nullable = false, length = 8)
    private String priority;

    @Column(name = "response_minutes", nullable = false)
    private int responseMinutes;

    @Column(name = "resolve_minutes", nullable = false)
    private int resolveMinutes;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SlaPolicyEntity() {
    }

    public SlaPolicyEntity(String scopeKey, String priority, int responseMinutes,
                           int resolveMinutes, boolean enabled, Instant now) {
        this.scopeKey = scopeKey;
        this.priority = priority;
        this.responseMinutes = responseMinutes;
        this.resolveMinutes = resolveMinutes;
        this.enabled = enabled;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getScopeKey() {
        return scopeKey;
    }

    public String getPriority() {
        return priority;
    }

    public int getResponseMinutes() {
        return responseMinutes;
    }

    public int getResolveMinutes() {
        return resolveMinutes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void update(int responseMinutes, int resolveMinutes, boolean enabled, Instant now) {
        this.responseMinutes = responseMinutes;
        this.resolveMinutes = resolveMinutes;
        this.enabled = enabled;
        this.updatedAt = now;
    }
}
