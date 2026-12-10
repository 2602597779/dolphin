package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 百炼 rerank 回归:请求映射、相关度排序/过滤、失败与未配 Key 降级。 */
class DashScopeRerankServiceTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "{\"output\":{\"results\":[]}}";

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rerank", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void reranksByRelevanceAndFiltersLowScores() {
        responseBody = "{\"output\":{\"results\":["
                + "{\"index\":2,\"relevance_score\":0.92},"
                + "{\"index\":0,\"relevance_score\":0.40},"
                + "{\"index\":1,\"relevance_score\":0.81}]}}";
        DashScopeRerankService service = service("test-key", 0.5, 3);

        List<KnowledgeCandidate> reranked = service.rerank("重置密码",
                candidates(), 3);

        assertThat(reranked).extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-2", "chunk-1");
        assertThat(reranked).extracting(KnowledgeCandidate::rerankScore)
                .containsExactly(0.92, 0.81);
        assertThat(lastBody.get()).contains("\"model\":\"qwen3-rerank\"")
                .contains("重置密码")
                .contains("\"top_n\":3")
                .contains("\"documents\"");
    }

    @Test
    void fallsBackToOriginalOrderWhenServerFails() {
        status = 500;
        DashScopeRerankService service = service("test-key", 0.0, 3);

        List<KnowledgeCandidate> reranked = service.rerank("query", candidates(), 2);

        assertThat(reranked).extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-0", "chunk-1");
    }

    @Test
    void fallsBackWithoutApiKeyAndSkipsHttpCall() {
        DashScopeRerankService service = service("", 0.0, 3);

        List<KnowledgeCandidate> reranked = service.rerank("query", candidates(), 3);

        assertThat(reranked).extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-0", "chunk-1", "chunk-2");
        assertThat(lastBody.get()).isNull();
    }

    @Test
    void emptyResultsReturnEmptyCandidates() {
        responseBody = "{\"output\":{\"results\":[]}}";
        DashScopeRerankService service = service("test-key", 0.0, 3);

        assertThat(service.rerank("query", candidates(), 3)).isEmpty();
    }

    @Test
    void malformedResponseFallsBack() {
        responseBody = "not-json";
        DashScopeRerankService service = service("test-key", 0.0, 3);

        assertThat(service.rerank("query", candidates(), 3))
                .extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-0", "chunk-1", "chunk-2");
    }

    private DashScopeRerankService service(String apiKey, double minScore, int topN) {
        KnowledgeProperties properties = new KnowledgeProperties();
        KnowledgeProperties.Retrieval retrieval = properties.getRetrieval();
        retrieval.setRerankEnabled(true);
        retrieval.setRerankBaseUrl(baseUrl);
        retrieval.setRerankPath("/rerank");
        retrieval.setRerankApiKey(apiKey);
        retrieval.setRerankModel("qwen3-rerank");
        retrieval.setRerankTimeoutSeconds(3);
        retrieval.setRerankMinRelevanceScore(minScore);
        retrieval.setRerankTopN(topN);
        return new DashScopeRerankService(properties, new ObjectMapper(),
                new KnowledgeRetrievalMetrics(new SimpleMeterRegistry()));
    }

    private static List<KnowledgeCandidate> candidates() {
        return List.of(
                new KnowledgeCandidate("chunk-0", "kb-0", 1, "标题0", "",
                        "文档0", 0.3, 0.2, 0.5),
                new KnowledgeCandidate("chunk-1", "kb-1", 1, "标题1", "",
                        "文档1", 0.4, 0.3, 0.6),
                new KnowledgeCandidate("chunk-2", "kb-2", 1, "标题2", "",
                        "文档2", 0.5, 0.4, 0.7));
    }
}
