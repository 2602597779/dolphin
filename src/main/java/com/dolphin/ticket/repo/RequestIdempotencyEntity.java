package com.dolphin.ticket.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * 提交幂等记录实体(表 request_idempotency)。
 *
 * <p>客户重复点击提交 / 网络重试会产生多条完全相同的受理请求。以
 * (scope, idem_key) 为主键:scope 绑定凭证(客户租户或内部渠道),idem_key 是
 * 客户端自带的 requestId。同一键只落一行,重复提交读回首次工单号,不重复跑图。
 *
 * <p>主键同时是并发兜底:多实例同时提交时数据库约束只放行一行,而不是靠应用层
 * "先查再写"的竞态窗口。
 */
@Entity
@Table(name = "request_idempotency")
@IdClass(RequestIdempotencyEntity.Key.class)
public class RequestIdempotencyEntity {

    @Id
    @Column(name = "scope", nullable = false, length = 128)
    private String scope;

    @Id
    @Column(name = "idem_key", nullable = false, length = 128)
    private String idemKey;

    @Column(name = "ticket_id", nullable = false, length = 64)
    private String ticketId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected RequestIdempotencyEntity() {
    }

    public RequestIdempotencyEntity(String scope, String idemKey, String ticketId, Instant createdAt) {
        this.scope = scope;
        this.idemKey = idemKey;
        this.ticketId = ticketId;
        this.createdAt = createdAt;
    }

    public String getScope() {
        return scope;
    }

    public String getIdemKey() {
        return idemKey;
    }

    public String getTicketId() {
        return ticketId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** 复合主键:凭证范围 + 请求号 */
    public static class Key implements Serializable {

        private String scope;

        private String idemKey;

        public Key() {
        }

        public Key(String scope, String idemKey) {
            this.scope = scope;
            this.idemKey = idemKey;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(scope, key.scope) && Objects.equals(idemKey, key.idemKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scope, idemKey);
        }
    }
}
