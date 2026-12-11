package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 索引 outbox(表 kb_index_outbox):发布/归档落待办,向量写入提交后执行并可重试。 */
@Entity
@Table(name = "kb_index_outbox")
public class KbIndexOutboxEntity {

    public static final String OP_PUBLISH = "PUBLISH";
    public static final String OP_REMOVE = "REMOVE";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "operation", nullable = false, length = 16)
    private String operation;

    @Column(name = "article_id", nullable = false, length = 128)
    private String articleId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 1024)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KbIndexOutboxEntity() {
    }

    public KbIndexOutboxEntity(String operation, String articleId, int versionNo, Instant now) {
        this.operation = operation;
        this.articleId = articleId;
        this.versionNo = versionNo;
        this.status = STATUS_PENDING;
        this.attempts = 0;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getOperation() {
        return operation;
    }

    public String getArticleId() {
        return articleId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public String getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
