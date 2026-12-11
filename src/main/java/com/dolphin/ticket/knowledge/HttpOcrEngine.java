package com.dolphin.ticket.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * HTTP OCR 引擎:调用 OpenAI 兼容的多模态对话接口(内网小鲁班网关同一协议)。
 *
 * <p>请求体固定为 {@code messages[0].content=[text, image_url(data:...;base64,...)]},
 * 从 {@code choices[0].message.content} 读结果。协议细节见 {@code dolphin.knowledge.ocr.*}。
 *
 * <p>注意:模型必须支持图片输入。网关上的 {@code auto} 当前可能路由到纯文本模型,
 * 因此模型名做成配置项,由部署方按实际可用的多模态模型填写。
 */
@Component
public class HttpOcrEngine implements OcrEngine {

    private static final Logger log = LoggerFactory.getLogger(HttpOcrEngine.class);

    private final KnowledgeProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpOcrEngine(KnowledgeProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int timeoutSeconds = Math.max(1, properties.getOcr().getTimeoutSeconds());
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
    }

    @Override
    public boolean available() {
        KnowledgeProperties.Ocr ocr = properties.getOcr();
        return ocr.isEnabled()
                && notBlank(ocr.getApiUrl())
                && notBlank(ocr.getApiKey());
    }

    @Override
    public String recognize(byte[] image, String mimeType) {
        if (!available()) {
            throw new KnowledgePipelineException("PARSING",
                    "OCR 未启用或未配置(dolphin.knowledge.ocr.enabled/api-key)");
        }
        if (image == null || image.length == 0) {
            throw new KnowledgePipelineException("PARSING", "OCR 输入图片为空");
        }
        KnowledgeProperties.Ocr ocr = properties.getOcr();
        try {
            String base64 = Base64.getEncoder().encodeToString(image);
            String dataUrl = "data:" + normalizeMime(mimeType) + ";base64," + base64;

            ObjectNode root = objectMapper.createObjectNode();
            root.put("model", ocr.getModel());
            if (ocr.getMaxTokens() > 0) {
                root.put("max_tokens", ocr.getMaxTokens());
            }
            ArrayNode messages = root.putArray("messages");
            ObjectNode userMessage = messages.addObject();
            userMessage.put("role", "user");
            ArrayNode content = userMessage.putArray("content");
            content.addObject().put("type", "text").put("text", ocr.getPrompt());
            ObjectNode imagePart = content.addObject();
            imagePart.put("type", "image_url");
            imagePart.putObject("image_url").put("url", dataUrl);

            String authorization = notBlank(ocr.getAuthPrefix())
                    ? ocr.getAuthPrefix() + " " + ocr.getApiKey()
                    : ocr.getApiKey();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(ocr.getApiUrl()))
                    .timeout(Duration.ofSeconds(Math.max(1, ocr.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", authorization)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(root), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new KnowledgePipelineException("PARSING",
                        "OCR 调用失败: HTTP " + response.statusCode() + " " + truncate(response.body()));
            }
            JsonNode json = objectMapper.readTree(response.body());
            JsonNode text = json.path("choices").path(0).path("message").path("content");
            if (text.isMissingNode() || text.isNull()) {
                throw new KnowledgePipelineException("PARSING",
                        "OCR 响应缺少 choices[0].message.content: " + truncate(response.body()));
            }
            log.info("OCR 识别完成,model:{},chars:{}", json.path("model").asText(ocr.getModel()),
                    text.asText().length());
            return text.asText();
        } catch (KnowledgePipelineException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KnowledgePipelineException("PARSING", "OCR 调用被中断");
        } catch (Exception e) {
            throw new KnowledgePipelineException("PARSING", "OCR 调用异常: " + e.getMessage());
        }
    }

    private static String normalizeMime(String mimeType) {
        if (!notBlank(mimeType) || !mimeType.toLowerCase().startsWith("image/")) {
            return "image/png";
        }
        return mimeType.toLowerCase();
    }

    private static String truncate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 500 ? body : body.substring(0, 500) + "...";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
