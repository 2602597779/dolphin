package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 百炼 DashScope 文本重排实现(qwen3-rerank / gte-rerank-v2)。
 *
 * <p>参考 smalldolphin 的 rerank 处理方式:按候选原文调用 rerank,
 * 按 relevance_score 降序返回并过滤最低分;任何失败(未配 Key、超时、非 2xx、
 * 响应不可解析)都降级为 RRF 原顺序,绝不阻断检索主链路。
 *
 * <p>用 JDK HttpClient + Jackson 直接调 HTTP,不引入 DashScope SDK。
 */
public class DashScopeRerankService implements RerankService {

    private static final Logger log = LoggerFactory.getLogger(DashScopeRerankService.class);

    /** 单条候选送入 rerank 的最大字符数(避免超模型 4000 token 上限) */
    private static final int MAX_DOCUMENT_CHARS = 4000;

    private final KnowledgeProperties.Retrieval config;
    private final ObjectMapper objectMapper;
    private final KnowledgeRetrievalMetrics metrics;
    private final HttpClient client;

    public DashScopeRerankService(KnowledgeProperties properties, ObjectMapper objectMapper,
                                  KnowledgeRetrievalMetrics metrics) {
        this.config = properties.getRetrieval();
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, config.getRerankTimeoutSeconds())))
                .build();
    }

    @Override
    public List<KnowledgeCandidate> rerank(String query, List<KnowledgeCandidate> candidates, int topN) {
        if (candidates == null || candidates.isEmpty() || topN <= 0) {
            return List.of();
        }
        long start = System.nanoTime();
        List<KnowledgeCandidate> fallback = candidates.stream().limit(topN).toList();
        if (config.getRerankApiKey() == null || config.getRerankApiKey().isBlank()) {
            log.warn("[kb] 未配置 rerank API Key,降级为 RRF 原顺序");
            metrics.recordRerank(0, System.nanoTime() - start, "fallback");
            return fallback;
        }
        try {
            String body = buildRequestBody(query, candidates, topN);
            HttpRequest request = HttpRequest.newBuilder(URI.create(resolveUrl()))
                    .timeout(Duration.ofSeconds(Math.max(1, config.getRerankTimeoutSeconds())))
                    .header("Authorization", "Bearer " + config.getRerankApiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("[kb] rerank 返回 HTTP {},降级为 RRF 原顺序", response.statusCode());
                metrics.recordRerank(0, System.nanoTime() - start, "fallback");
                return fallback;
            }
            List<KnowledgeCandidate> reranked = parseResponse(response.body(), candidates, topN);
            if (reranked.isEmpty()) {
                metrics.recordRerank(0, System.nanoTime() - start, "empty");
            } else {
                metrics.recordRerank(reranked.size(), System.nanoTime() - start, "success");
            }
            return reranked;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[kb] rerank 调用被中断,降级为 RRF 原顺序");
            metrics.recordRerank(0, System.nanoTime() - start, "fallback");
            return fallback;
        } catch (Exception e) {
            log.warn("[kb] rerank 调用失败,降级为 RRF 原顺序: {}", e.getMessage());
            metrics.recordRerank(0, System.nanoTime() - start, "fallback");
            return fallback;
        }
    }

    private String buildRequestBody(String query, List<KnowledgeCandidate> candidates, int topN)
            throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", config.getRerankModel());
        ObjectNode input = root.putObject("input");
        input.put("query", query);
        ArrayNode documents = input.putArray("documents");
        for (KnowledgeCandidate candidate : candidates) {
            String text = candidate.text() == null ? "" : candidate.text();
            documents.add(text.length() <= MAX_DOCUMENT_CHARS
                    ? text : text.substring(0, MAX_DOCUMENT_CHARS));
        }
        ObjectNode parameters = root.putObject("parameters");
        parameters.put("return_documents", false);
        parameters.put("top_n", topN);
        return objectMapper.writeValueAsString(root);
    }

    private List<KnowledgeCandidate> parseResponse(String body, List<KnowledgeCandidate> candidates,
                                                   int topN) throws Exception {
        JsonNode results = objectMapper.readTree(body).path("output").path("results");
        if (!results.isArray()) {
            log.warn("[kb] rerank 响应缺少 output.results,降级为 RRF 原顺序");
            return candidates.stream().limit(topN).toList();
        }
        double minScore = config.getRerankMinRelevanceScore();
        List<KnowledgeCandidate> reranked = new ArrayList<>();
        for (JsonNode result : results) {
            int index = result.path("index").asInt(-1);
            if (index < 0 || index >= candidates.size()) {
                continue;
            }
            double score = result.has("relevance_score")
                    ? result.path("relevance_score").asDouble()
                    : result.path("score").asDouble();
            if (score + 1e-9 < minScore) {
                continue;
            }
            KnowledgeCandidate candidate = candidates.get(index);
            reranked.add(new KnowledgeCandidate(candidate.chunkId(), candidate.articleId(),
                    candidate.version(), candidate.title(), candidate.headingPath(), candidate.text(),
                    candidate.vectorScore(), candidate.keywordScore(), candidate.fusedScore(), score));
        }
        reranked.sort(Comparator.comparingDouble(KnowledgeCandidate::rerankScore).reversed());
        return reranked.stream().limit(topN).toList();
    }

    private String resolveUrl() {
        String base = config.getRerankBaseUrl() == null ? "" : config.getRerankBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String path = config.getRerankPath() == null ? "" : config.getRerankPath().trim();
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return base + path;
    }
}
