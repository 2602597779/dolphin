package com.dolphin.ticket.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Qdrant 向量库适配(零第三方依赖,只用 JDK HttpClient + Jackson 调 REST API)。
 *
 * <p>替换 {@link org.springframework.ai.vectorstore.SimpleVectorStore} 时上层无感知:
 * {@link TicketRetriever} / {@code KnowledgeIndexer} 只面向 Spring AI {@link VectorStore}。
 *
 * <p>关键约束与映射:
 * <ul>
 *   <li>Qdrant point id 只接受 UUID/整数,而 chunkId 形如 {@code kb:article:v1:0};
 *       因此用 {@link UUID#nameUUIDFromBytes} 做确定性映射,原 ID 存 payload {@code _docId}。</li>
 *   <li>chunk 正文存 payload {@code _text},其余 metadata 原样进 payload,便于过滤与回读。</li>
 *   <li>过滤表达式(Spring AI {@link Filter.Expression})翻译为 Qdrant filter:
 *       AND→must、OR→should、NE/NIN→must_not、IN→match.any、比较→range。</li>
 *   <li>collection 在首次写入时按向量维度自动创建(Cosine 距离);检索时 collection 不存在返回空。</li>
 * </ul>
 */
public class QdrantVectorStore implements VectorStore, VectorStoreInventory {

    private static final Logger log = LoggerFactory.getLogger(QdrantVectorStore.class);
    private static final String PAYLOAD_DOC_ID = "_docId";
    private static final String PAYLOAD_TEXT = "_text";

    private final EmbeddingModel embeddingModel;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String collection;
    private final String apiKey;
    private final int dimension;
    private final int timeoutSeconds;
    private volatile boolean collectionReady;

    public QdrantVectorStore(EmbeddingModel embeddingModel, ObjectMapper objectMapper,
                             String baseUrl, String collection, String apiKey,
                             int dimension, int timeoutSeconds) {
        this.embeddingModel = embeddingModel;
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.collection = collection;
        this.apiKey = apiKey;
        this.dimension = dimension;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(this.timeoutSeconds))
                .build();
    }

    @Override
    public void add(List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return;
        }
        List<float[]> vectors = new ArrayList<>(documents.size());
        for (Document document : documents) {
            vectors.add(embeddingModel.embed(document));
        }
        ensureCollection(vectors.get(0).length);

        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode points = body.putArray("points");
        for (int index = 0; index < documents.size(); index++) {
            Document document = documents.get(index);
            ObjectNode point = points.addObject();
            point.put("id", pointId(document.getId()));
            ArrayNode vector = point.putArray("vector");
            for (float value : vectors.get(index)) {
                vector.add(value);
            }
            ObjectNode payload = point.putObject("payload");
            payload.put(PAYLOAD_DOC_ID, document.getId());
            payload.put(PAYLOAD_TEXT, document.getText());
            document.getMetadata().forEach((key, value) -> payload.set(key, objectMapper.valueToTree(value)));
        }
        exchange("POST", "/collections/" + collection + "/points?wait=true", body);
        log.info("[qdrant] 写入完成 collection={} points={}", collection, documents.size());
    }

    @Override
    public void delete(List<String> idList) {
        if (idList == null || idList.isEmpty()) {
            return;
        }
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode points = body.putArray("points");
        idList.forEach(id -> points.add(pointId(id)));
        exchange("POST", "/collections/" + collection + "/points/delete?wait=true", body);
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        if (filterExpression == null) {
            return;
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.set("filter", QdrantFilterConverter.toFilter(filterExpression));
        exchange("POST", "/collections/" + collection + "/points/delete?wait=true", body);
    }

    @Override
    public List<Document> similaritySearch(SearchRequest request) {
        if (request == null || request.getQuery() == null || request.getQuery().isBlank()) {
            return List.of();
        }
        float[] vector = embeddingModel.embed(request.getQuery());
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode array = body.putArray("vector");
        for (float value : vector) {
            array.add(value);
        }
        body.put("limit", Math.max(1, request.getTopK()));
        body.put("with_payload", true);
        if (request.getSimilarityThreshold() > 0) {
            body.put("score_threshold", request.getSimilarityThreshold());
        }
        if (request.getFilterExpression() != null) {
            body.set("filter", QdrantFilterConverter.toFilter(request.getFilterExpression()));
        }

        JsonNode response;
        try {
            response = exchange("POST", "/collections/" + collection + "/points/search", body);
        } catch (QdrantNotFoundException e) {
            log.warn("[qdrant] collection 不存在,返回空结果 collection={}", collection);
            return List.of();
        }
        JsonNode result = response.path("result");
        if (!result.isArray()) {
            return List.of();
        }
        List<Document> documents = new ArrayList<>(result.size());
        for (JsonNode point : result) {
            JsonNode payload = point.path("payload");
            String docId = payload.path(PAYLOAD_DOC_ID).asText(point.path("id").asText());
            String text = payload.path(PAYLOAD_TEXT).asText("");
            Map<String, Object> metadata = new HashMap<>();
            payload.fields().forEachRemaining(entry -> {
                if (!PAYLOAD_DOC_ID.equals(entry.getKey()) && !PAYLOAD_TEXT.equals(entry.getKey())) {
                    metadata.put(entry.getKey(), objectMapper.convertValue(entry.getValue(), Object.class));
                }
            });
            documents.add(Document.builder()
                    .id(docId)
                    .text(text)
                    .metadata(metadata)
                    .score(point.path("score").asDouble())
                    .build());
        }
        return documents;
    }

    @Override
    public Set<String> indexedIds() {
        Set<String> ids = new LinkedHashSet<>();
        JsonNode offset = null;
        do {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("limit", 1000);
            body.put("with_vector", false);
            body.putArray("with_payload").add(PAYLOAD_DOC_ID);
            if (offset != null) {
                body.set("offset", offset);
            }
            JsonNode response;
            try {
                response = exchange("POST", "/collections/" + collection + "/points/scroll", body);
            } catch (QdrantNotFoundException e) {
                return ids;
            }
            JsonNode result = response.path("result");
            for (JsonNode point : result.path("points")) {
                String docId = point.path("payload").path(PAYLOAD_DOC_ID).asText(null);
                if (docId != null && !docId.isBlank()) {
                    ids.add(docId);
                }
            }
            offset = result.path("next_page_offset");
            if (offset.isMissingNode() || offset.isNull()) {
                offset = null;
            }
        } while (offset != null);
        return ids;
    }

    private void ensureCollection(int vectorSize) {
        if (collectionReady) {
            return;
        }
        int size = dimension > 0 ? dimension : vectorSize;
        boolean exists = collectionExists();
        if (!exists) {
            ObjectNode body = objectMapper.createObjectNode();
            ObjectNode vectors = body.putObject("vectors");
            vectors.put("size", size);
            vectors.put("distance", "Cosine");
            exchange("PUT", "/collections/" + collection, body);
            log.info("[qdrant] 已创建 collection={} size={} distance=Cosine", collection, size);
        }
        collectionReady = true;
    }

    private boolean collectionExists() {
        try {
            exchange("GET", "/collections/" + collection, null);
            return true;
        } catch (QdrantNotFoundException e) {
            return false;
        }
    }

    private JsonNode exchange(String method, String path, JsonNode body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type", "application/json");
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("api-key", apiKey);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(
                    body.toString(), StandardCharsets.UTF_8));
        }
        try {
            HttpResponse<String> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 404) {
                throw new QdrantNotFoundException(path);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Qdrant " + method + " " + path
                        + " 失败: HTTP " + response.statusCode() + " " + response.body());
            }
            String responseBody = response.body();
            return responseBody == null || responseBody.isBlank()
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(responseBody);
        } catch (QdrantNotFoundException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Qdrant 调用被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant 调用异常: " + e.getMessage(), e);
        }
    }

    /** chunkId → Qdrant 可接受的确定性 UUID */
    static String pointId(String documentId) {
        return UUID.nameUUIDFromBytes(("dolphin:" + documentId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static final class QdrantNotFoundException extends RuntimeException {
        private QdrantNotFoundException(String path) {
            super("Qdrant 资源不存在: " + path);
        }
    }
}
