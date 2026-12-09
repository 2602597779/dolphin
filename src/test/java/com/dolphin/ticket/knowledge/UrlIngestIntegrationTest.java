package com.dolphin.ticket.knowledge;

import com.dolphin.identity.OperatorSeeder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * URL 摄取端到端回归:本地 HTTP 服务提供 HTML → 抓取 → 正文提取 → 草稿;
 * 非 HTML 内容明确拒绝。测试显式关闭内网拦截,否则本地服务会被 SSRF 防护挡下。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-url;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-url-vector-store.json",
        "dolphin.knowledge.url-fetch.block-private-networks=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class UrlIngestIntegrationTest {

    private static HttpServer server;
    private static String baseUrl;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/doc", exchange -> {
            String html = """
                    <html><head><title>URL 知识文档</title></head><body>
                      <nav>导航菜单</nav>
                      <article>
                        <h1>ECS 重置密码</h1>
                        <p>进入控制台选择实例并重置密码。</p>
                        <table><tr><th>参数</th><th>说明</th></tr>
                        <tr><td>port</td><td>端口</td></tr></table>
                      </article>
                      <script>alert(1)</script>
                    </body></html>""";
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/binary", exchange -> {
            byte[] body = new byte[]{1, 2, 3, 4};
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void urlHtmlIsFetchedExtractedAndDrafted() throws Exception {
        String body = mockMvc.perform(post("/api/knowledge/sources/url")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + baseUrl + "/doc\",\"tenantId\":\"cust-001\"}")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = awaitJob(objectMapper.readTree(body).get("id").asText());
        assertThat(job.get("status").asText()).isEqualTo("READY");
        String articleId = job.get("articleId").asText();

        String detail = mockMvc.perform(get("/api/knowledge/articles/" + articleId)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode detailNode = objectMapper.readTree(detail);
        assertThat(detailNode.get("article").get("title").asText()).isEqualTo("URL 知识文档");
        assertThat(detailNode.get("content").asText())
                .contains("ECS 重置密码", "进入控制台选择实例并重置密码。", "port | 端口")
                .doesNotContain("导航菜单", "alert(1)");
    }

    @Test
    void nonHtmlContentIsRejected() throws Exception {
        mockMvc.perform(post("/api/knowledge/sources/url")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + baseUrl + "/binary\",\"tenantId\":\"cust-001\"}")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isBadRequest());
    }

    private JsonNode awaitJob(String jobId) throws Exception {
        JsonNode job = null;
        for (int i = 0; i < 100; i++) {
            String body = mockMvc.perform(get("/api/knowledge/jobs/" + jobId)
                            .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            job = objectMapper.readTree(body);
            String status = job.get("status").asText();
            if ("READY".equals(status) || "FAILED".equals(status)) {
                return job;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("摄取任务未在超时时间内完成: " + job);
    }
}
