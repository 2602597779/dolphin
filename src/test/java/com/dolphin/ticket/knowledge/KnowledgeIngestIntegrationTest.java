package com.dolphin.ticket.knowledge;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.OperatorSeeder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 摄取接口端到端回归:上传 → 异步任务 → 草稿;去重幂等;权限边界;跨租户 404。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-ingest;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-ingest-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class KnowledgeIngestIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void agentUploadsMarkdownAndGetsDraftArticle() throws Exception {
        String content = "# 上传验证\n\n这是一篇通过 Markdown 上传进入草稿箱的知识文档,内容足够长。";
        MockMultipartFile file = new MockMultipartFile("file", "upload.md", "text/markdown",
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("title", "上传验证文档")
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String jobId = objectMapper.readTree(body).get("id").asText();

        JsonNode job = awaitJob(jobId);
        assertThat(job.get("status").asText()).isEqualTo("READY");
        String articleId = job.get("articleId").asText();
        assertThat(articleId).startsWith("kb-");

        mockMvc.perform(get("/api/knowledge/articles/" + articleId)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());
    }

    @Test
    void gbkUploadIsDecodedToUtf8() throws Exception {
        String content = "# GBK 编码验证\n\n这是一篇使用 GBK 编码上传的知识文档,内容足够长以通过清洗门禁。";
        MockMultipartFile file = new MockMultipartFile("file", "gbk.md", "text/markdown",
                content.getBytes(java.nio.charset.Charset.forName("GBK")));

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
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
        assertThat(objectMapper.readTree(detail).get("content").asText())
                .contains("GBK 编码验证");
    }

    @Test
    void pdfUploadIsParsedToDraft() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "manual.pdf", "application/pdf",
                DocumentParserTest.samplePdf("PDFUploadKnowledge"));

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = awaitJob(objectMapper.readTree(body).get("id").asText());
        assertThat(job.get("status").asText()).isEqualTo("READY");

        String detail = mockMvc.perform(get("/api/knowledge/articles/" + job.get("articleId").asText())
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(detail).get("content").asText())
                .contains("PDFUploadKnowledge");
    }

    @Test
    void docxUploadIsParsedToDraft() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "manual.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                DocumentParserTest.sampleDocx());

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = awaitJob(objectMapper.readTree(body).get("id").asText());
        assertThat(job.get("status").asText()).isEqualTo("READY");

        String detail = mockMvc.perform(get("/api/knowledge/articles/" + job.get("articleId").asText())
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(detail).get("content").asText())
                .contains("Word 知识文档");
    }

    @Test
    void duplicateContentReturnsExistingArticle() throws Exception {
        String content = "# 去重验证\n\n这是一篇用于验证租户内精确去重的知识文档,内容足够长。";
        MockMultipartFile file = new MockMultipartFile("file", "dup.md", "text/markdown",
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        String first = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode firstJob = awaitJob(objectMapper.readTree(first).get("id").asText());

        String second = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode secondJob = objectMapper.readTree(second);

        assertThat(secondJob.get("status").asText()).isEqualTo("READY");
        assertThat(secondJob.get("articleId").asText())
                .isEqualTo(firstJob.get("articleId").asText());
    }

    @Test
    void unsupportedFileTypeIsRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "manual.exe", "application/octet-stream",
                "binary".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isBadRequest());
    }

    @Test
    void permissionsSeparateIngestReviewAndManage() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "perm.md", "text/markdown",
                "# 权限验证\n\n这是一篇用于验证知识库权限边界的文档,内容足够长。"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_APPROVER))
                .andExpect(status().isForbidden());

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = awaitJob(objectMapper.readTree(body).get("id").asText());
        String articleId = job.get("articleId").asText();

        mockMvc.perform(post("/api/knowledge/articles/" + articleId + "/submit")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/knowledge/articles/" + articleId + "/approve")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/knowledge/articles/" + articleId + "/approve")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_APPROVER))
                .andExpect(status().isOk());
    }

    @Test
    void crossTenantArticleDetailIsNotFound() throws Exception {
        String content = "# 跨租户验证\n\n这篇知识属于客户A,客户B读取详情必须返回 404。";
        MockMultipartFile file = new MockMultipartFile("file", "tenant.md", "text/markdown",
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        String body = mockMvc.perform(multipart("/api/knowledge/sources/upload")
                        .file(file)
                        .param("visibility", "TENANT")
                        .param("tenantId", "cust-001")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = awaitJob(objectMapper.readTree(body).get("id").asText());
        String articleId = job.get("articleId").asText();

        mockMvc.perform(get("/api/knowledge/articles/" + articleId)
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_BETA))
                .andExpect(status().isNotFound());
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
