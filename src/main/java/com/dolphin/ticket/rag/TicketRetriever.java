package com.dolphin.ticket.rag;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.knowledge.KnowledgeAclService;
import com.dolphin.ticket.knowledge.repo.KbAclEntryEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 相似知识检索器:向量召回 → 状态/ACL 过滤 → 结构化引用。
 *
 * <p>只有已发布版本可被召回;ACL 在拼 prompt 前裁决,越权内容不会交给模型。
 * 向量库按 topK×3 过采样后内存过滤(SimpleVectorStore 元数据过滤能力有限),
 * 迁移 pgvector/Qdrant 后可下推为原生 filter,调用方接口不变。
 */
@Component
public class TicketRetriever {

    /** 相似度阈值:低于此分数的片段视为不相关,避免向 prompt 注入噪声 */
    private static final double SIMILARITY_THRESHOLD = 0.30;

    private final VectorStore vectorStore;
    private final KbArticleRepository articleRepository;
    private final KnowledgeAclService aclService;

    public TicketRetriever(VectorStore vectorStore, KbArticleRepository articleRepository,
                           KnowledgeAclService aclService) {
        this.vectorStore = vectorStore;
        this.articleRepository = articleRepository;
        this.aclService = aclService;
    }

    /** 检索命中:文章/版本/标题/标题路径/片段 */
    public record KnowledgeHit(String articleId, int version, String title,
                               String headingPath, String snippet) {
    }

    /** 系统内部视角(告警诊断):只召回全局已发布知识 */
    public List<String> retrieveGlobal(String query, int topK) {
        return retrieveHits(query, topK, Principal.system(), true).stream()
                .map(TicketRetriever::format)
                .toList();
    }

    /** 工单/客户视角:按租户过滤,受限知识按客户角色裁决 */
    public List<String> retrieve(String query, int topK, String tenantId) {
        Principal principal = tenantId == null || tenantId.isBlank()
                ? Principal.customer("__none__", "__none__")
                : Principal.customer(tenantId, tenantId);
        return retrieveHits(query, topK, principal, false).stream()
                .map(TicketRetriever::format)
                .toList();
    }

    /** 兼容旧调用(匿名会话):只召回全局已发布知识 */
    public List<String> retrieve(String query, int topK) {
        return retrieveGlobal(query, topK);
    }

    /** 结构化检索:供 /api/knowledge/search 与调试使用 */
    public List<KnowledgeHit> search(String query, int topK, Principal principal) {
        return retrieveHits(query, topK, principal, false);
    }

    private List<KnowledgeHit> retrieveHits(String query, int topK, Principal principal,
                                            boolean globalOnly) {
        if (query == null || query.isBlank() || topK <= 0) {
            return List.of();
        }
        List<Document> docs = vectorStore.similaritySearch(SearchRequest.builder()
                .query(query)
                .topK(Math.min(60, Math.max(topK * 3, topK)))
                .similarityThreshold(SIMILARITY_THRESHOLD)
                .build());
        if (docs == null || docs.isEmpty()) {
            return List.of();
        }
        Map<String, Document> byArticle = new LinkedHashMap<>();
        for (Document doc : docs) {
            String articleId = stringMeta(doc, "articleId");
            if (articleId == null || byArticle.containsKey(articleId)) {
                continue;
            }
            if (!KbArticleEntity.STATUS_PUBLISHED.equals(stringMeta(doc, "status"))) {
                continue;
            }
            if (globalOnly && !"GLOBAL".equals(stringMeta(doc, "tenantId"))) {
                continue;
            }
            byArticle.put(articleId, doc);
        }
        if (byArticle.isEmpty()) {
            return List.of();
        }
        Map<String, KbArticleEntity> articles = new LinkedHashMap<>();
        articleRepository.findAllById(byArticle.keySet())
                .forEach(article -> articles.put(article.getId(), article));
        Map<String, List<KbAclEntryEntity>> acl = aclService.loadAcl(byArticle.keySet());

        List<KnowledgeHit> hits = new ArrayList<>();
        for (Map.Entry<String, Document> entry : byArticle.entrySet()) {
            KbArticleEntity article = articles.get(entry.getKey());
            if (article == null) {
                continue;
            }
            Document doc = entry.getValue();
            int version = intMeta(doc, "version");
            // 以 publishedVersion 为准:改稿期间工作版本是 DRAFT,但旧发布版本仍可检索
            if (article.getPublishedVersion() == null || article.getPublishedVersion() != version) {
                continue; // 旧版本残留索引/未发布版本不召回
            }
            if (!aclService.canRead(article, principal, acl)) {
                continue;
            }
            String text = doc.getText() == null ? "" : doc.getText();
            hits.add(new KnowledgeHit(article.getId(), version,
                    stringMeta(doc, "title") == null ? article.getTitle() : stringMeta(doc, "title"),
                    stringMeta(doc, "headingPath") == null ? "" : stringMeta(doc, "headingPath"),
                    text.length() <= 400 ? text : text.substring(0, 400) + "…"));
            if (hits.size() >= topK) {
                break;
            }
        }
        return hits;
    }

    private static String format(KnowledgeHit hit) {
        String heading = hit.headingPath().isBlank() ? "" : " / " + hit.headingPath();
        return "[知识#" + hit.articleId() + " v" + hit.version() + " " + hit.title() + heading
                + "] " + hit.snippet();
    }

    private static String stringMeta(Document doc, String key) {
        Object value = doc.getMetadata().get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int intMeta(Document doc, String key) {
        Object value = doc.getMetadata().get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? -1 : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
