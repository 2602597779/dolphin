package com.dolphin.customer.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 客户结果通知联系方式(表 customer_contact)。
 *
 * <p>一个租户可配置多个联系方式(当前仅 WEBHOOK);enabled=false 即停止外发而不删历史。
 */
@Entity
@Table(name = "customer_contact")
public class CustomerContactEntity {

    public static final String CHANNEL_WEBHOOK = "WEBHOOK";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "channel", nullable = false, length = 32)
    private String channel;

    @Column(name = "address", nullable = false, length = 512)
    private String address;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected CustomerContactEntity() {
    }

    public CustomerContactEntity(String tenantId, String channel, String address, boolean enabled, Instant now) {
        this.tenantId = tenantId;
        this.channel = channel;
        this.address = address;
        this.enabled = enabled;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getChannel() {
        return channel;
    }

    public String getAddress() {
        return address;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
