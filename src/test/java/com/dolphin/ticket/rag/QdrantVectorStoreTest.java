package com.dolphin.ticket.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Qdrant REST 适配:collection 自动创建、写入映射、检索回读、删除与 ID 枚举。 */
class QdrantVectorStoreTest {

    private HttpServer server;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> requests = new ArrayList<>();
    private volatile boolean collectionExists = true;
    private volatile String searchResponse = "{\"result\":[]}";
    private volatile String scrollResponse = "{\"result\":{\"points\":[],\"next_page_offset\":null}}";
    private volatile String lastBody = "";
    private volatile String apiKeyHeader = "";

    private QdrantVectorStore store;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(method + " " + path);
            lastBody = body;
            apiKeyHeader = exchange.getRequestHeaders().getFirst("api-key");

            int status = 200;
            String response = "{\"result\":{}}";
            if (path.startsWith("/collections/") && method.equals("GET")) {
                status = collectionExists ? 200 : 404;
                response = collectionExists ? "{\"result\":{}}" : "{\"status\":{\"error\":\"not found\"}}";
            } else if (path.startsWith("/collections/") && method.equals("PUT")) {
                collectionExists = true;
            } else if (path.endsWith("/points/search")) {
                if (!collectionExists) {
                    status = 404;
                    response = "{\"status\":{\"error\":\"not found\"}}";
                } else {
                    response = searchResponse;
                }
            } else if (path.endsWith("/points/scroll")) {
                response = scrollResponse;
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        store = new QdrantVectorStore(new FixedEmbeddingModel(), objectMapper,
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "dolphin_knowledge", "secret", 3, 5);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void addCreatesCollectionAndMapsDocumentFields() throws Exception {
        collectionExists = false;
        Document document = Document.builder()
                .id("kb:a:v1:0")
                .text("正文内容")
                .metadata(Map.<String, Object>of("visibility", "GLOBAL", "title", "标题"))
                .build();

        store.add(List.of(document));

        assertThat(requests).contains(
                "GET /collections/dolphin_knowledge",
                "PUT /collections/dolphin_knowledge")
                .contains("POST /collections/dolphin_knowledge/points");
        assertThat(apiKeyHeader).isEqualTo("secret");

        JsonNode point = objectMapper.readTree(lastBody).path("points").path(0);
        assertThat(point.path("id").asText()).matches("[0-9a-f-]{36}");
        assertThat(point.path("vector")).hasSize(3);
        assertThat(point.path("payload").path("_docId").asText()).isEqualTo("kb:a:v1:0");
        assertThat(point.path("payload").path("_text").asText()).isEqualTo("正文内容");
        assertThat(point.path("payload").path("visibility").asText()).isEqualTo("GLOBAL");
    }

    @Test
    void similaritySearchRestoresOriginalIdTextMetadataAndScore() throws Exception {
        searchResponse = """
                {"result":[{"id":"point-uuid","score":0.87,"payload":{
                  "_docId":"kb:a:v1:1","_text":"命中的片段",
                  "title":"知识标题","visibility":"GLOBAL","chunkIndex":"1"}}]}
                """;
        FilterExpressionBuilder builder = new FilterExpressionBuilder();

        List<Document> documents = store.similaritySearch(SearchRequest.builder()
                .query("如何重置密码")
                .topK(5)
                .similarityThreshold(0.3)
                .filterExpression(builder.eq("visibility", "GLOBAL").build())
                .build());

        assertThat(documents).hasSize(1);
        Document document = documents.get(0);
        assertThat(document.getId()).isEqualTo("kb:a:v1:1");
        assertThat(document.getText()).isEqualTo("命中的片段");
        assertThat(document.getScore()).isEqualTo(0.87);
        assertThat(document.getMetadata()).containsEntry("title", "知识标题")
                .doesNotContainKey("_docId")
                .doesNotContainKey("_text");

        JsonNode request = objectMapper.readTree(lastBody);
        assertThat(request.path("limit").asInt()).isEqualTo(5);
        assertThat(request.path("score_threshold").asDouble()).isEqualTo(0.3);
        assertThat(request.path("filter").path("must").path(0).path("key").asText())
                .isEqualTo("visibility");
    }

    @Test
    void searchReturnsEmptyWhenCollectionMissing() {
        collectionExists = false;

        List<Document> documents = store.similaritySearch(
                SearchRequest.builder().query("任意查询").topK(3).build());

        assertThat(documents).isEmpty();
    }

    @Test
    void deleteMapsIdsToDeterministicUuid() throws Exception {
        store.delete(List.of("kb:a:v1:0"));

        JsonNode body = objectMapper.readTree(lastBody);
        assertThat(body.path("points").path(0).asText())
                .isEqualTo(QdrantVectorStore.pointId("kb:a:v1:0"))
                .isEqualTo(QdrantVectorStore.pointId("kb:a:v1:0"));
    }

    @Test
    void indexedIdsReadsPayloadDocIdThroughScroll() {
        scrollResponse = """
                {"result":{"points":[
                  {"payload":{"_docId":"kb:a:v1:0"}},
                  {"payload":{"_docId":"kb:a:v1:1"}}
                ],"next_page_offset":null}}
                """;

        assertThat(store.indexedIds()).containsExactlyInAnyOrder("kb:a:v1:0", "kb:a:v1:1");
        assertThat(requests).contains("POST /collections/dolphin_knowledge/points/scroll");
    }

    private static final class FixedEmbeddingModel implements EmbeddingModel {

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public float[] embed(Document document) {
            return new float[]{0.1f, 0.2f, 0.3f};
        }

        @Override
        public float[] embed(String text) {
            return new float[]{0.4f, 0.5f, 0.6f};
        }
    }
}
