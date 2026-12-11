package com.dolphin.ticket.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HTTP OCR 引擎:OpenAI 兼容请求组装、响应解析、鉴权头与失败语义。 */
class HttpOcrEngineTest {

    private HttpServer server;
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "{\"model\":\"vl\",\"choices\":[{\"message\":{\"content\":\"识别出的文字\"}}]}";

    private KnowledgeProperties properties;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ocr", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        properties = new KnowledgeProperties();
        KnowledgeProperties.Ocr ocr = properties.getOcr();
        ocr.setEnabled(true);
        ocr.setApiKey("test-key");
        ocr.setApiUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/ocr");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsOpenAiCompatibleRequestAndParsesContent() {
        KnowledgeProperties.Ocr ocr = properties.getOcr();
        ocr.setModel("qwen-vl-test");
        ocr.setAuthPrefix("Bearer");

        HttpOcrEngine engine = new HttpOcrEngine(properties, new ObjectMapper());

        String text = engine.recognize(new byte[]{1, 2, 3}, "image/png");

        assertThat(text).isEqualTo("识别出的文字");
        assertThat(authorization.get()).isEqualTo("Bearer test-key");
        assertThat(requestBody.get())
                .contains("\"model\":\"qwen-vl-test\"")
                .contains("\"image_url\"")
                .contains("data:image/png;base64,")
                .contains("\"type\":\"text\"");
    }

    @Test
    void unavailableWithoutApiKey() {
        properties.getOcr().setApiKey("");
        HttpOcrEngine engine = new HttpOcrEngine(properties, new ObjectMapper());

        assertThat(engine.available()).isFalse();
        assertThatThrownBy(() -> engine.recognize(new byte[]{1}, "image/png"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("OCR 未启用或未配置");
    }

    @Test
    void nonSuccessStatusIsRejected() {
        status = 500;
        responseBody = "{\"error\":\"boom\"}";
        HttpOcrEngine engine = new HttpOcrEngine(properties, new ObjectMapper());

        assertThatThrownBy(() -> engine.recognize(new byte[]{1}, "image/png"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void malformedResponseIsRejected() {
        responseBody = "{\"model\":\"vl\"}";
        HttpOcrEngine engine = new HttpOcrEngine(properties, new ObjectMapper());

        assertThatThrownBy(() -> engine.recognize(new byte[]{1}, "image/png"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("choices[0].message.content");
    }
}
