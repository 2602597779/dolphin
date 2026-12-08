package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 知识 chunk 台账(表 kb_chunk):分块文本与向量 ID 的唯一权威记录。
 *
 * <p>chunk 文本落库,意味着重建索引不需要重新解析原文;向量库只是派生索引,
 * 归档/改版时按这里记录的 chunkId 精确删除。
 */
@Entity
@Table(name = "kb_chunk")
public class KbChunkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false, length = 64)
    private String articleId;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(name = "chunk_id", nullable = false, length = 128)
    private String chunkId;

    @Column(name = "heading_path", length = 512)
    private String headingPath;

    @Column(name = "token_count", nullable = false)
    private int tokenCount;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Lob
    @Column(name = "chunk_text", nullable = false)
    private String chunkText;

    @Column(name = "embedding_model", length = 128)
    private String embeddingModel;

    @Column(name = "indexed_at")
    private Instant indexedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KbChunkEntity() {
    }

    public KbChunkEntity(String articleId, int version, int chunkIndex, String chunkId,
                         String headingPath, int tokenCount, String contentHash, String chunkText,
                         Instant now) {
        this.articleId = articleId;
        this.version = version;
        this.chunkIndex = chunkIndex;
        this.chunkId = chunkId;
        this.headingPath = headingPath;
        this.tokenCount = tokenCount;
        this.contentHash = contentHash;
        this.chunkText = chunkText;
        this.createdAt = now;
    }

    public void markIndexed(String embeddingModel, Instant now) {
        this.embeddingModel = embeddingModel;
        this.indexedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getArticleId() {
        return articleId;
    }

    public int getVersion() {
        return version;
    }

    public int getChunkIndex() {
        return chunkIndex;
    }

    public String getChunkId() {
        return chunkId;
    }

    public String getHeadingPath() {
        return headingPath;
    }

    public int getTokenCount() {
        return tokenCount;
    }

    public String getContentHash() {
        return contentHash;
    }

    public String getChunkText() {
        return chunkText;
    }

    public String getEmbeddingModel() {
        return embeddingModel;
    }

    public Instant getIndexedAt() {
        return indexedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
