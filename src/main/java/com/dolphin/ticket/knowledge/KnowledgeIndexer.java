package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import com.dolphin.ticket.rag.VectorStoreFilePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 知识向量索引器:发布时把 chunk 写入向量库,改版/归档时按台账精确删除。
 *
 * <p>向量库是派生索引,chunk 文本与 ID 以 {@code kb_chunk} 为准:
 * 重建索引不重新解析原文,也不依赖向量库自身的元数据能力。
 */
@Component
public class KnowledgeIndexer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexer.class);

    private final VectorStore vectorStore;
    private final VectorStoreFilePersistence persistence;
    private final KbChunkRepository chunkRepository;
    private final String embeddingModel;

    public KnowledgeIndexer(VectorStore vectorStore, VectorStoreFilePersistence persistence,
                            KbChunkRepository chunkRepository,
                            @Value("${spring.ai.openai.embedding.options.model:unknown}") String embeddingModel) {
        this.vectorStore = vectorStore;
        this.persistence = persistence;
        this.chunkRepository = chunkRepository;
        this.embeddingModel = embeddingModel;
    }

    /** 索引一个已发布版本,返回写入的 chunk 数 */
    public int index(KbArticleEntity article, KbArticleVersionEntity version) {
        List<KbChunkEntity> chunks = chunkRepository
                .findByArticleIdAndVersionOrderByChunkIndexAsc(article.getId(), version.getVersion());
        if (chunks.isEmpty()) {
            throw new KnowledgePipelineException("INDEXING", "文章没有可索引的 chunk");
        }
        List<Document> documents = chunks.stream()
                .map(chunk -> Document.builder()
                        .id(chunk.getChunkId())
                        .text(chunk.getChunkText())
                        .metadata(Map.of(
                                "articleId", article.getId(),
                                "version", String.valueOf(version.getVersion()),
                                "tenantId", article.getTenantId() == null ? "GLOBAL" : article.getTenantId(),
                                "title", version.getTitle(),
                                "chunkIndex", String.valueOf(chunk.getChunkIndex()),
                                "headingPath", chunk.getHeadingPath() == null ? "" : chunk.getHeadingPath(),
                                "status", KbArticleEntity.STATUS_PUBLISHED,
                                "visibility", article.getVisibility()))
                        .build())
                .toList();
        vectorStore.add(documents);
        Instant now = Instant.now();
        chunks.forEach(chunk -> chunk.markIndexed(embeddingModel, now));
        chunkRepository.saveAll(chunks);
        persistSnapshot();
        log.info("[kb] 索引完成 articleId={} version={} chunks={}",
                article.getId(), version.getVersion(), documents.size());
        return documents.size();
    }

    /** 删除指定版本的索引与 chunk 台账(改版切换/归档) */
    public void remove(String articleId, int version) {
        List<String> ids = chunkRepository
                .findByArticleIdAndVersionOrderByChunkIndexAsc(articleId, version).stream()
                .map(KbChunkEntity::getChunkId)
                .toList();
        if (!ids.isEmpty()) {
            vectorStore.delete(ids);
        }
        chunkRepository.deleteByArticleIdAndVersion(articleId, version);
        persistSnapshot();
        log.info("[kb] 已删除版本索引 articleId={} version={} chunks={}", articleId, version, ids.size());
    }

    /** 按 ID 删除孤儿向量(一致性巡检修复用),不触碰 chunk 台账 */
    public void deleteVectors(java.util.Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        vectorStore.delete(new java.util.ArrayList<>(ids));
        persistSnapshot();
        log.info("[kb] 已删除孤儿向量 count={}", ids.size());
    }

    /** 删除文章全部版本索引(删除/重建前清理) */
    public void removeArticle(String articleId) {
        List<KbChunkEntity> chunks = chunkRepository.findByArticleId(articleId);
        List<String> ids = chunks.stream().map(KbChunkEntity::getChunkId).toList();
        if (!ids.isEmpty()) {
            vectorStore.delete(ids);
        }
        chunkRepository.deleteAll(chunks);
        persistSnapshot();
    }

    private void persistSnapshot() {
        if (vectorStore instanceof SimpleVectorStore simple) {
            persistence.saveFrom(simple);
        }
    }
}
