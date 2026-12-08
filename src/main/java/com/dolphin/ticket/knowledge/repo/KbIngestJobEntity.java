package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 摄取任务(表 kb_ingest_job):分阶段状态、进度、错误与重试次数。 */
@Entity
@Table(name = "kb_ingest_job")
public class KbIngestJobEntity {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";

    public static final String STAGE_RECEIVED = "RECEIVED";
    public static final String STAGE_PARSING = "PARSING";
    public static final String STAGE_CLEANING = "CLEANING";
    public static final String STAGE_CHUNKING = "CHUNKING";
    public static final String STAGE_READY = "READY";

    @Id
    @Column(name = "id", length = 64)
    private String id;

    @Column(name = "source_document_id", nullable = false, length = 64)
    private String sourceDocumentId;

    @Column(name = "article_id", length = 64)
    private String articleId;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "stage", nullable = false, length = 16)
    private String stage;

    @Column(name = "progress", nullable = false)
    private int progress;

    @Column(name = "error", length = 1024)
    private String error;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KbIngestJobEntity() {
    }

    public KbIngestJobEntity(String id, String sourceDocumentId, Instant now) {
        this.id = id;
        this.sourceDocumentId = sourceDocumentId;
        this.status = STATUS_RUNNING;
        this.stage = STAGE_RECEIVED;
        this.progress = 0;
        this.attempts = 0;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void advance(String stage, int progress, Instant now) {
        this.stage = stage;
        this.progress = progress;
        this.status = STATUS_RUNNING;
        this.updatedAt = now;
    }

    public void ready(String articleId, Instant now) {
        this.articleId = articleId;
        this.stage = STAGE_READY;
        this.progress = 100;
        this.status = STATUS_READY;
        this.error = null;
        this.updatedAt = now;
    }

    public void fail(String stage, String error, Instant now) {
        this.stage = stage;
        this.status = STATUS_FAILED;
        this.error = error == null || error.length() <= 1024 ? error : error.substring(0, 1024);
        this.updatedAt = now;
    }

    public void retry(Instant now) {
        this.status = STATUS_RUNNING;
        this.stage = STAGE_RECEIVED;
        this.progress = 0;
        this.error = null;
        this.attempts++;
        this.updatedAt = now;
    }

    public String getId() {
        return id;
    }

    public String getSourceDocumentId() {
        return sourceDocumentId;
    }

    public String getArticleId() {
        return articleId;
    }

    public String getStatus() {
        return status;
    }

    public String getStage() {
        return stage;
    }

    public int getProgress() {
        return progress;
    }

    public String getError() {
        return error;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
