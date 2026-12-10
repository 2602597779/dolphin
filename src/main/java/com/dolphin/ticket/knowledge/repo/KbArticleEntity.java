package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 知识文章主数据(表 kb_article)。
 *
 * <p>{@code status} 是当前工作版本的生命周期;{@code publishedVersion} 是当前对外检索的版本。
 * 已发布文章改稿时 status 回到 DRAFT、publishedVersion 保持不变——旧版本继续可检索,
 * 新版本审核通过后才原子切换。
 */
@Entity
@Table(name = "kb_article")
public class KbArticleEntity {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING_REVIEW = "PENDING_REVIEW";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    public static final String VISIBILITY_GLOBAL = "GLOBAL";
    public static final String VISIBILITY_TENANT = "TENANT";
    public static final String VISIBILITY_RESTRICTED = "RESTRICTED";

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_TICKET = "TICKET";
    public static final String SOURCE_SEED = "SEED";

    @Id
    @Column(name = "id", length = 64)
    private String id;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "title", nullable = false, length = 256)
    private String title;

    @Column(name = "category", length = 64)
    private String category;

    @Column(name = "tags", length = 512)
    private String tags;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "published_version")
    private Integer publishedVersion;

    @Column(name = "source", nullable = false, length = 16)
    private String source;

    @Column(name = "source_ticket_id", length = 64)
    private String sourceTicketId;

    @Column(name = "author", length = 64)
    private String author;

    @Column(name = "reviewer", length = 64)
    private String reviewer;

    @Column(name = "visibility", nullable = false, length = 16)
    private String visibility;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    /** 下次复审到期时间(发布/刷新时设置);到期由治理巡检提醒 */
    @Column(name = "next_review_at")
    private Instant nextReviewAt;

    /** 最近一次治理提醒时间,避免同一轮巡检重复通知 */
    @Column(name = "review_reminded_at")
    private Instant reviewRemindedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KbArticleEntity() {
    }

    public KbArticleEntity(String id, String tenantId, String title, String category, String tags,
                           String source, String sourceTicketId, String author, String visibility,
                           Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.title = title;
        this.category = category;
        this.tags = tags;
        this.status = STATUS_DRAFT;
        this.version = 1;
        this.source = source;
        this.sourceTicketId = sourceTicketId;
        this.author = author;
        this.visibility = visibility;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void startNewVersion(Instant now) {
        this.version++;
        this.status = STATUS_DRAFT;
        this.submittedAt = null;
        this.updatedAt = now;
    }

    public void submit(Instant now) {
        this.status = STATUS_PENDING_REVIEW;
        this.submittedAt = now;
        this.reviewRemindedAt = null;
        this.updatedAt = now;
    }

    public void publish(String reviewer, Instant now) {
        publish(reviewer, now, null);
    }

    /** 发布并设置下次复审到期时间(到期由治理巡检提醒) */
    public void publish(String reviewer, Instant now, Instant nextReviewAt) {
        this.status = STATUS_PUBLISHED;
        this.publishedVersion = this.version;
        this.reviewer = reviewer;
        this.publishedAt = now;
        this.archivedAt = null;
        this.nextReviewAt = nextReviewAt;
        this.reviewRemindedAt = null;
        this.updatedAt = now;
    }

    public void reject(Instant now) {
        this.status = STATUS_DRAFT;
        this.submittedAt = null;
        this.reviewRemindedAt = null;
        this.updatedAt = now;
    }

    public void archive(Instant now) {
        this.status = STATUS_ARCHIVED;
        // 归档即下架:清空对外版本,避免任何检索路径继续命中
        this.publishedVersion = null;
        this.archivedAt = now;
        this.nextReviewAt = null;
        this.reviewRemindedAt = null;
        this.updatedAt = now;
    }

    public void restore(Instant now) {
        this.status = STATUS_DRAFT;
        this.archivedAt = null;
        this.nextReviewAt = null;
        this.updatedAt = now;
    }

    /** 复审确认:顺延到下一个复审周期 */
    public void refreshReview(Instant now, Instant nextReviewAt) {
        this.nextReviewAt = nextReviewAt;
        this.reviewRemindedAt = null;
        this.updatedAt = now;
    }

    /** 记录治理提醒时间,避免巡检重复通知 */
    public void markReviewReminded(Instant now) {
        this.reviewRemindedAt = now;
    }

    public void touch(Instant now) {
        this.updatedAt = now;
    }

    public String getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public String getStatus() {
        return status;
    }

    public int getVersion() {
        return version;
    }

    public Integer getPublishedVersion() {
        return publishedVersion;
    }

    public String getSource() {
        return source;
    }

    public String getSourceTicketId() {
        return sourceTicketId;
    }

    public String getAuthor() {
        return author;
    }

    public String getReviewer() {
        return reviewer;
    }

    public String getVisibility() {
        return visibility;
    }

    public void setVisibility(String visibility) {
        this.visibility = visibility;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public Instant getNextReviewAt() {
        return nextReviewAt;
    }

    public Instant getReviewRemindedAt() {
        return reviewRemindedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
