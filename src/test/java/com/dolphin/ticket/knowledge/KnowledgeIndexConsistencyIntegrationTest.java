package com.dolphin.ticket.knowledge;

import com.dolphin.identity.OperatorSeeder;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 索引一致性巡检回归:种子索引健康、缺失向量/孤儿向量/未标记台账可被发现并修复。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-consistency;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-consistency-vector-store.json",
        "dolphin.knowledge.consistency.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class KnowledgeIndexConsistencyIntegrationTest {

    @Autowired
    private KnowledgeIndexConsistencyService consistencyService;
    @Autowired
    private KbArticleRepository articleRepository;
    @Autowired
    private KbChunkRepository chunkRepository;
    @Autowired
    private VectorStore vectorStore;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private MockMvc mockMvc;

    @Test
    void seededIndexIsHealthy() {
        KnowledgeIndexConsistencyService.Report report = consistencyService.check();

        assertThat(report.inventoryAvailable()).isTrue();
        assertThat(report.missingVectors()).isZero();
        assertThat(report.orphanVectors()).isZero();
        assertThat(report.unindexedChunks()).isZero();
        assertThat(report.modelMismatchChunks()).isZero();
        assertThat(report.staleLedgerChunks()).isZero();
        assertThat(report.healthy()).isTrue();
    }

    @Test
    void missingVectorIsDetectedAndRepaired() {
        KbChunkEntity chunk = firstPublishedChunk();
        vectorStore.delete(List.of(chunk.getChunkId()));

        KnowledgeIndexConsistencyService.Report broken = consistencyService.check();
        assertThat(broken.missingVectors()).isGreaterThanOrEqualTo(1);
        assertThat(broken.healthy()).isFalse();

        KnowledgeIndexConsistencyService.Report repaired = consistencyService.repair();
        assertThat(repaired.repairedArticles()).isGreaterThanOrEqualTo(1);
        assertThat(consistencyService.check().healthy()).isTrue();
    }

    @Test
    void orphanVectorIsDetectedAndDeleted() {
        vectorStore.add(List.of(Document.builder()
                .id("orphan-consistency-test")
                .text("孤儿向量内容")
                .build()));

        KnowledgeIndexConsistencyService.Report broken = consistencyService.check();
        assertThat(broken.orphanVectors()).isGreaterThanOrEqualTo(1);
        assertThat(broken.healthy()).isFalse();

        KnowledgeIndexConsistencyService.Report repaired = consistencyService.repair();
        assertThat(repaired.deletedOrphans()).isGreaterThanOrEqualTo(1);
        assertThat(consistencyService.check().orphanVectors()).isZero();
    }

    @Test
    void unindexedLedgerIsDetectedAndRepaired() {
        KbChunkEntity chunk = firstPublishedChunk();
        jdbcTemplate.update("update kb_chunk set indexed_at = null, embedding_model = null "
                + "where chunk_id = ?", chunk.getChunkId());

        KnowledgeIndexConsistencyService.Report broken = consistencyService.check();
        assertThat(broken.unindexedChunks()).isGreaterThanOrEqualTo(1);
        assertThat(broken.healthy()).isFalse();

        consistencyService.repair();
        assertThat(consistencyService.check().healthy()).isTrue();
    }

    @Test
    void adminEndpointsExposeCheckAndRepair() throws Exception {
        mockMvc.perform(post("/api/knowledge/admin/index-consistency/repair")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/knowledge/admin/index-consistency")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/knowledge/admin/index-consistency")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isForbidden());
    }

    private KbChunkEntity firstPublishedChunk() {
        KbArticleEntity article = articleRepository
                .findByStatusOrderByUpdatedAtDesc(KbArticleEntity.STATUS_PUBLISHED).stream()
                .filter(candidate -> candidate.getPublishedVersion() != null)
                .findFirst()
                .orElseThrow();
        List<KbChunkEntity> chunks = chunkRepository.findByArticleIdAndVersionOrderByChunkIndexAsc(
                article.getId(), article.getPublishedVersion());
        assertThat(chunks).isNotEmpty();
        return chunks.get(0);
    }
}
