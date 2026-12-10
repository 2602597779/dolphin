package com.dolphin.ticket.rag;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.knowledge.KnowledgeAclService;
import com.dolphin.ticket.knowledge.KnowledgeGapService;
import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.dolphin.ticket.knowledge.repo.KbAclEntryEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 知识检索器:向量 + 关键词混合召回 → RRF 融合 → rerank → 状态/ACL 过滤 → 结构化引用。
 *
 * <p>只有已发布版本可被召回;ACL 在拼 prompt 前裁决,越权内容不会交给模型。
 * 向量库按 topK×oversample 过采样后内存过滤(SimpleVectorStore 元数据过滤能力有限),
 * 迁移 pgvector/Qdrant 后可下推为原生 filter,调用方接口不变。
 *
 * <p>关键词召回覆盖产品名/错误码/专有名词等向量不敏感的场景;
 * 两路结果用 RRF 融合,避免不同分数量纲直接相加。
 */
@Component
public class TicketRetriever {

    private static final Logger log = LoggerFactory.getLogger(TicketRetriever.class);

    private final VectorStore vectorStore;
    private final KbArticleRepository articleRepository;
    private final KnowledgeAclService aclService;
    private final KeywordKnowledgeSearcher keywordSearcher;
    private final RerankService rerankService;
    private final KnowledgeQualityGate qualityGate;
    private final KnowledgeRetrievalMetrics metrics;
    private final KnowledgeFeedbackRanker feedbackRanker;
    private final KnowledgeGapService gapService;
    private final KnowledgeProperties properties;

    public TicketRetriever(VectorStore vectorStore, KbArticleRepository articleRepository,
                           KnowledgeAclService aclService, KeywordKnowledgeSearcher keywordSearcher,
                           RerankService rerankService, KnowledgeQualityGate qualityGate,
                           KnowledgeRetrievalMetrics metrics, KnowledgeFeedbackRanker feedbackRanker,
                           KnowledgeGapService gapService, KnowledgeProperties properties) {
        this.vectorStore = vectorStore;
        this.articleRepository = articleRepository;
        this.aclService = aclService;
        this.keywordSearcher = keywordSearcher;
        this.rerankService = rerankService;
        this.qualityGate = qualityGate;
        this.metrics = metrics;
        this.feedbackRanker = feedbackRanker;
        this.gapService = gapService;
        this.properties = properties;
    }

    /** 检索命中:文章/版本/chunk 定位/标题/标题路径/片段/相关度 */
    public record KnowledgeHit(String articleId, int version, String chunkId, int chunkIndex,
                               String title, String headingPath, String snippet,
                               double score, double fusedScore) {
    }

    /** 系统内部视角(告警诊断):只召回全局已发布知识 */
    public List<String> retrieveGlobal(String query, int topK) {
        return formatAll(retrieveHits(query, topK, Principal.system(), true));
    }

    /** 工单/客户视角:按租户过滤,受限知识按客户角色裁决 */
    public List<String> retrieve(String query, int topK, String tenantId) {
        Principal principal = tenantId == null || tenantId.isBlank()
                ? Principal.customer("__none__", "__none__")
                : Principal.customer(tenantId, tenantId);
        return formatAll(retrieveHits(query, topK, principal, false));
    }

    /** 兼容旧调用(匿名会话):只召回全局已发布知识 */
    public List<String> retrieve(String query, int topK) {
        return retrieveGlobal(query, topK);
    }

    /** 结构化检索:供 /api/knowledge/search 与调试使用 */
    public List<KnowledgeHit> search(String query, int topK, Principal principal) {
        return retrieveHits(query, topK, principal, false);
    }

    /** 结构化检索(全局视角):供 RagQaHandler 等内部链路使用 */
    public List<KnowledgeHit> searchGlobal(String query, int topK) {
        return retrieveHits(query, topK, Principal.system(), true);
    }

    /** 质量闸门:判断这批命中是否足以支撑回答 */
    public KnowledgeQualityGate.Assessment assess(List<KnowledgeHit> hits) {
        return qualityGate.assess(hits);
    }

    private List<String> formatAll(List<KnowledgeHit> hits) {
        List<String> formatted = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            formatted.add(format(i + 1, hits.get(i)));
        }
        return formatted;
    }

    private List<KnowledgeHit> retrieveHits(String query, int topK, Principal principal,
                                            boolean globalOnly) {
        if (query == null || query.isBlank() || topK <= 0) {
            return List.of();
        }
        long start = System.nanoTime();
        KnowledgeProperties.Retrieval config = properties.getRetrieval();

        // 1. 向量召回(租户/全局条件下推到向量库 metadata filter)
        long vectorStart = System.nanoTime();
        SearchRequest.Builder searchRequest = SearchRequest.builder()
                .query(query)
                .topK(oversampleTopK(topK, config))
                .similarityThreshold(config.getVectorSimilarityThreshold());
        Filter.Expression prefilter = vectorFilter(principal, globalOnly);
        if (prefilter != null) {
            searchRequest.filterExpression(prefilter);
        }
        List<Document> docs = vectorStore.similaritySearch(searchRequest.build());
        List<Document> vectorDocs = docs == null ? List.of() : docs;
        metrics.recordVector(vectorDocs.size(), System.nanoTime() - vectorStart);

        // 2. 关键词召回(失败时降级为纯向量,不阻断主链路)
        List<KeywordKnowledgeSearcher.KeywordHit> keywordHits = List.of();
        if (config.isHybridEnabled()) {
            long keywordStart = System.nanoTime();
            try {
                String keywordTenant = principal.isCustomer() ? principal.tenantId() : null;
                keywordHits = keywordSearcher.search(query, keywordTenant, globalOnly);
            } catch (Exception e) {
                log.warn("[kb] 关键词召回失败,降级为纯向量检索: {}", e.getMessage());
            }
            metrics.recordKeyword(keywordHits.size(), System.nanoTime() - keywordStart);
        }

        // 3. 两路结果按 chunkId 建索引,RRF 融合
        Map<String, Document> vectorById = new LinkedHashMap<>();
        for (Document doc : vectorDocs) {
            if (doc != null && doc.getId() != null) {
                vectorById.putIfAbsent(doc.getId(), doc);
            }
        }
        Map<String, KeywordKnowledgeSearcher.KeywordHit> keywordById = new LinkedHashMap<>();
        for (KeywordKnowledgeSearcher.KeywordHit hit : keywordHits) {
            keywordById.putIfAbsent(hit.chunk().getChunkId(), hit);
        }
        List<ReciprocalRankFusion.Ranked> fused = ReciprocalRankFusion.fuse(
                new ArrayList<>(vectorById.keySet()),
                keywordHits.stream().map(hit -> hit.chunk().getChunkId()).toList(),
                config.getRrfK());
        metrics.recordFused(fused.size());

        // 4. 物化为候选
        List<KnowledgeCandidate> candidates = new ArrayList<>(fused.size());
        for (ReciprocalRankFusion.Ranked ranked : fused) {
            Document doc = vectorById.get(ranked.id());
            KeywordKnowledgeSearcher.KeywordHit keywordHit = keywordById.get(ranked.id());
            if (doc == null && keywordHit == null) {
                continue;
            }
            KbChunkEntity chunk = keywordHit == null ? null : keywordHit.chunk();
            String articleId = doc != null ? stringMeta(doc, "articleId") : chunk.getArticleId();
            int version = doc != null ? intMeta(doc, "version") : chunk.getVersion();
            String title = doc != null ? stringMeta(doc, "title") : null;
            String headingPath = doc != null ? stringMeta(doc, "headingPath") : chunk.getHeadingPath();
            String text = doc != null ? doc.getText() : chunk.getChunkText();
            double vectorScore = doc == null ? 0.0 : scoreOf(doc);
            double keywordScore = keywordHit == null ? 0.0 : keywordHit.score();
            candidates.add(new KnowledgeCandidate(ranked.id(), articleId, version, title,
                    headingPath, text, vectorScore, keywordScore, ranked.score()));
        }

        // 5. 可选 rerank(默认 no-op)
        if (config.isRerankEnabled() && !candidates.isEmpty()) {
            int rerankTopN = Math.max(topK, Math.min(config.getRerankTopN(), candidates.size()));
            candidates = rerankService.rerank(query, candidates, rerankTopN);
        }

        // 6. 版本/租户/ACL 过滤 + 按文章去重
        List<KnowledgeHit> hits = filterAndDedupe(candidates, topK, principal, globalOnly);
        metrics.recordTotal(System.nanoTime() - start, !hits.isEmpty());
        recordGap(query, principal, globalOnly, hits);
        return hits;
    }

    /** 无召回/低置信留痕,供知识缺口聚合;留痕失败不影响检索 */
    private void recordGap(String query, Principal principal, boolean globalOnly,
                           List<KnowledgeHit> hits) {
        if (gapService == null) {
            return;
        }
        String tenantId = principal != null && principal.isCustomer() ? principal.tenantId() : null;
        String source = globalOnly ? "SYSTEM" : (tenantId == null ? "OPERATOR" : "CUSTOMER");
        if (hits.isEmpty()) {
            gapService.record(query, tenantId, KnowledgeGapService.OUTCOME_NO_RECALL,
                    0, 0.0, "no_recall", source);
            return;
        }
        KnowledgeQualityGate.Assessment assessment = qualityGate.assess(hits);
        if (!assessment.sufficient()) {
            double topScore = hits.stream().mapToDouble(KnowledgeHit::score).max().orElse(0.0);
            gapService.record(query, tenantId, KnowledgeGapService.OUTCOME_LOW_CONFIDENCE,
                    hits.size(), topScore, assessment.reason(), source);
        }
    }

    private List<KnowledgeHit> filterAndDedupe(List<KnowledgeCandidate> candidates, int topK,
                                               Principal principal, boolean globalOnly) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<String> articleIds = new LinkedHashSet<>();
        for (KnowledgeCandidate candidate : candidates) {
            if (candidate.articleId() != null) {
                articleIds.add(candidate.articleId());
            }
        }
        Map<String, KbArticleEntity> articles = new LinkedHashMap<>();
        articleRepository.findAllById(articleIds)
                .forEach(article -> articles.put(article.getId(), article));
        Map<String, List<KbAclEntryEntity>> acl = aclService.loadAcl(articleIds);

        // 反馈回流:有用率只调整顺序,不改变质量闸门
        Map<String, Double> feedbackFactors = feedbackRanker.factors(articleIds);
        metrics.recordFeedbackAdjusted(feedbackFactors.size());
        List<KnowledgeCandidate> ordered = orderByFeedback(candidates, feedbackFactors);

        Set<String> seenArticles = new HashSet<>();
        List<KnowledgeHit> hits = new ArrayList<>();
        for (KnowledgeCandidate candidate : ordered) {
            KbArticleEntity article = articles.get(candidate.articleId());
            if (article == null) {
                metrics.recordFiltered("missing");
                continue;
            }
            // 以 publishedVersion 为准:改稿期间工作版本是 DRAFT,但旧发布版本仍可检索
            if (article.getPublishedVersion() == null
                    || article.getPublishedVersion() != candidate.version()) {
                metrics.recordFiltered("version");
                continue;
            }
            if (globalOnly && !KbArticleEntity.VISIBILITY_GLOBAL.equals(article.getVisibility())) {
                metrics.recordFiltered("tenant");
                continue;
            }
            if (!aclService.canRead(article, principal, acl)) {
                metrics.recordFiltered("acl");
                continue;
            }
            if (!seenArticles.add(article.getId())) {
                continue;
            }
            String title = candidate.title() == null ? article.getTitle() : candidate.title();
            String headingPath = candidate.headingPath() == null ? "" : candidate.headingPath();
            String text = candidate.text() == null ? "" : candidate.text();
            double relevance = Math.max(candidate.rerankScore(),
                    Math.max(candidate.vectorScore(), candidate.keywordScore()));
            hits.add(new KnowledgeHit(article.getId(), candidate.version(), candidate.chunkId(),
                    chunkIndexOf(candidate.chunkId()), title, headingPath,
                    snippet(text), relevance, candidate.fusedScore()));
            if (hits.size() >= topK) {
                break;
            }
        }
        return hits;
    }

    /**
     * 按「基础排序分 × 反馈因子」重排;无反馈因子时保持原顺序。
     *
     * <p>基础分优先用 rerank 分(已真实重排时),否则用 RRF 融合分;
     * 反馈因子只做小幅加权/降权,不应完全覆盖召回相关度。
     * package 可见便于单测排序边界。
     */
    static List<KnowledgeCandidate> orderByFeedback(List<KnowledgeCandidate> candidates,
                                                    Map<String, Double> factors) {
        if (candidates == null || candidates.isEmpty() || factors == null || factors.isEmpty()) {
            return candidates == null ? List.of() : candidates;
        }
        List<KnowledgeCandidate> ordered = new ArrayList<>(candidates);
        ordered.sort(java.util.Comparator.comparingDouble((KnowledgeCandidate candidate) ->
                        rankingScore(candidate) * factors.getOrDefault(candidate.articleId(), 1.0))
                .reversed());
        return ordered;
    }

    private static double rankingScore(KnowledgeCandidate candidate) {
        return candidate.rerankScore() > 0 ? candidate.rerankScore() : candidate.fusedScore();
    }

    /**
     * 向量召回前置过滤:把「全局/租户」条件下推到向量库 metadata。
     *
     * <ul>
     *   <li>系统内部(globalOnly):只取 GLOBAL;</li>
     *   <li>客户:取 GLOBAL + 本租户,并保留全局受限文档(tenantId=GLOBAL 且 RESTRICTED)
     *       让 ACL 做最终裁决;</li>
     *   <li>运营:可能跨租户访问 RESTRICTED,不做租户前置过滤,只靠后置 ACL。</li>
     * </ul>
     */
    static Filter.Expression vectorFilter(Principal principal, boolean globalOnly) {
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        if (globalOnly || principal == null || principal.isSystem()) {
            return builder.eq("visibility", KbArticleEntity.VISIBILITY_GLOBAL).build();
        }
        if (!principal.isCustomer()) {
            return null;
        }
        String tenantId = principal.tenantId() == null ? "" : principal.tenantId();
        return builder.or(
                builder.eq("visibility", KbArticleEntity.VISIBILITY_GLOBAL),
                builder.or(
                        builder.eq("tenantId", tenantId),
                        builder.and(
                                builder.eq("tenantId", "GLOBAL"),
                                builder.eq("visibility", KbArticleEntity.VISIBILITY_RESTRICTED))))
                .build();
    }

    private static int oversampleTopK(int topK, KnowledgeProperties.Retrieval config) {
        int factor = Math.max(1, config.getOversampleFactor());
        return Math.min(200, Math.max(topK * factor, topK));
    }

    /** 拼给模型的单条上下文(带编号,便于引用后处理) */
    public static String format(int index, KnowledgeHit hit) {
        String heading = hit.headingPath().isBlank() ? "" : " / " + hit.headingPath();
        String locator = hit.chunkIndex() < 0 ? "" : " ·片段" + hit.chunkIndex();
        return "[" + index + "] [知识#" + hit.articleId() + " v" + hit.version() + locator
                + " " + hit.title() + heading + "] " + hit.snippet();
    }

    /** 从 chunkId（kb:article:vN:index）提取片段序号;无法解析返回 -1 */
    static int chunkIndexOf(String chunkId) {
        if (chunkId == null || chunkId.isBlank()) {
            return -1;
        }
        int separator = chunkId.lastIndexOf(':');
        if (separator < 0 || separator == chunkId.length() - 1) {
            return -1;
        }
        try {
            return Integer.parseInt(chunkId.substring(separator + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String snippet(String text) {
        return text.length() <= 400 ? text : text.substring(0, 400) + "…";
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

    private static double scoreOf(Document doc) {
        return doc.getScore() == null ? 0.0 : doc.getScore();
    }
}
