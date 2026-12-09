package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/** 知识来源原始文档(表 kb_source_document):清洗前的原文与去重键。 */
@Entity
@Table(name = "kb_source_document")
public class KbSourceDocumentEntity {

    public static final String TYPE_PASTE = "PASTE";
    public static final String TYPE_UPLOAD = "UPLOAD";
    public static final String TYPE_URL = "URL";
    public static final String TYPE_TICKET = "TICKET";

    @Id
    @Column(name = "id", length = 64)
    private String id;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "source_type", nullable = false, length = 16)
    private String sourceType;

    @Column(name = "title", length = 512)
    private String title;

    @Column(name = "filename", length = 256)
    private String filename;

    @Column(name = "mime_type", length = 128)
    private String mimeType;

    /** 去重键 = tenantId + '|' + contentHash(租户内精确去重) */
    @Column(name = "content_key", nullable = false, length = 160)
    private String contentKey;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "visibility", nullable = false, length = 16)
    private String visibility;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Lob
    @Column(name = "raw_content", nullable = false)
    private String rawContent;

    @Column(name = "article_id", length = 64)
    private String articleId;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KbSourceDocumentEntity() {
    }

    public KbSourceDocumentEntity(String id, String tenantId, String sourceType, String filename,
                                  String mimeType, String contentKey, String contentHash,
                                  String visibility, String rawContent, String createdBy, Instant now) {
        this(id, tenantId, sourceType, null, filename, mimeType, contentKey, contentHash,
                visibility, rawContent, createdBy, now);
    }

    public KbSourceDocumentEntity(String id, String tenantId, String sourceType, String title,
                                  String filename, String mimeType, String contentKey, String contentHash,
                                  String visibility, String rawContent, String createdBy, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.sourceType = sourceType;
        this.title = title == null || title.isBlank() ? null : title.trim();
        this.filename = filename;
        this.mimeType = mimeType;
        this.contentKey = contentKey;
        this.contentHash = contentHash;
        this.visibility = visibility == null || visibility.isBlank() ? "TENANT" : visibility;
        this.sizeBytes = rawContent == null ? 0 : rawContent.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        this.rawContent = rawContent;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    public String getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getSourceType() {
        return sourceType;
    }

    public String getTitle() {
        return title;
    }

    public String getFilename() {
        return filename;
    }

    public String getMimeType() {
        return mimeType;
    }

    public String getContentKey() {
        return contentKey;
    }

    public String getContentHash() {
        return contentHash;
    }

    public String getVisibility() {
        return visibility;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getRawContent() {
        return rawContent;
    }

    public String getArticleId() {
        return articleId;
    }

    public void setArticleId(String articleId) {
        this.articleId = articleId;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
