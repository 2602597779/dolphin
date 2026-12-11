package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 基础设施配置。
 *
 * <p>默认使用 Spring AI 内置的 {@link SimpleVectorStore}(内存 + 余弦相似度);
 * {@code dolphin.rag.vector-store=qdrant} 时切换为 {@link QdrantVectorStore}(REST,零第三方依赖),
 * 上层 {@link TicketRetriever}/{@code KnowledgeIndexer} 面向 VectorStore 接口编程,无需改动。
 *
 * <p>构建后立即从文件快照恢复({@link VectorStoreFilePersistence}):快照内含 embedding,
 * 重启不重新调用远端 API。
 */
@Configuration
public class RagConfig {

    private static final Logger log = LoggerFactory.getLogger(RagConfig.class);

    @Bean
    public VectorStore vectorStore(EmbeddingModel embeddingModel,
                                   VectorStoreFilePersistence persistence,
                                   ObjectMapper objectMapper,
                                   @Value("${dolphin.rag.vector-store:simple}") String vectorStoreKind,
                                   @Value("${dolphin.rag.qdrant.url:http://localhost:6333}") String qdrantUrl,
                                   @Value("${dolphin.rag.qdrant.collection:dolphin_knowledge}") String qdrantCollection,
                                   @Value("${dolphin.rag.qdrant.api-key:}") String qdrantApiKey,
                                   @Value("${dolphin.rag.qdrant.dimension:1024}") int qdrantDimension,
                                   @Value("${dolphin.rag.qdrant.timeout-seconds:10}") int qdrantTimeoutSeconds) {
        if ("qdrant".equalsIgnoreCase(vectorStoreKind)) {
            log.info("[kb] 向量库=qdrant url={} collection={}", qdrantUrl, qdrantCollection);
            return new QdrantVectorStore(embeddingModel, objectMapper, qdrantUrl,
                    qdrantCollection, qdrantApiKey, qdrantDimension, qdrantTimeoutSeconds);
        }
        SimpleVectorStore store = new InspectableSimpleVectorStore(embeddingModel);
        persistence.loadInto(store);
        return store;
    }

    /**
     * 重排实现:开启且配置了 Key 走百炼 DashScope,否则 no-op。
     *
     * <p>「开启但没配 Key」按 no-op 处理并在启动日志提示,避免配置半开导致检索失败;
     * 调用失败同样在 {@link DashScopeRerankService} 内部降级为 RRF 原顺序。
     */
    @Bean
    @ConditionalOnMissingBean(RerankService.class)
    public RerankService rerankService(KnowledgeProperties properties, ObjectMapper objectMapper,
                                       KnowledgeRetrievalMetrics metrics) {
        KnowledgeProperties.Retrieval retrieval = properties.getRetrieval();
        if (retrieval.isRerankEnabled()
                && retrieval.getRerankApiKey() != null
                && !retrieval.getRerankApiKey().isBlank()) {
            log.info("[kb] rerank 已启用: model={} baseUrl={}",
                    retrieval.getRerankModel(), retrieval.getRerankBaseUrl());
            return new DashScopeRerankService(properties, objectMapper, metrics);
        }
        if (retrieval.isRerankEnabled()) {
            log.warn("[kb] rerank 已开启但未配置 API Key,降级为 no-op");
        }
        return new NoOpRerankService();
    }
}
