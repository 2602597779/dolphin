package com.dolphin.ticket.knowledge;

import com.dolphin.identity.OperatorSeeder;
import com.dolphin.ticket.knowledge.repo.KbGapQueryEntity;
import com.dolphin.ticket.knowledge.repo.KbGapQueryRepository;
import com.dolphin.ticket.rag.TicketRetriever;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 知识缺口回归:无召回/低置信留痕、按 query 聚合、保留期清理与接口权限。 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-gap;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-gap-vector-store.json",
        "dolphin.knowledge.gap.retention-days=180"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class KnowledgeGapIntegrationTest {

    @Autowired
    private KnowledgeGapService gapService;
    @Autowired
    private KbGapQueryRepository gapRepository;
    @Autowired
    private TicketRetriever retriever;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private MockMvc mockMvc;

    @Test
    void aggregatesGapsByQueryAndTruncatesLongInput() {
        gapService.record("如何开通对象存储冷归档", "cust-001",
                KnowledgeGapService.OUTCOME_NO_RECALL, 0, 0, "no_recall", "CUSTOMER");
        gapService.record("如何开通对象存储冷归档", "cust-002",
                KnowledgeGapService.OUTCOME_LOW_CONFIDENCE, 2, 0.21, "low_score", "CUSTOMER");
        gapService.record("x".repeat(600), "cust-001",
                KnowledgeGapService.OUTCOME_NO_RECALL, 0, 0, "no_recall", "CUSTOMER");

        List<KnowledgeGapService.GapSummary> gaps = gapService.topGaps(1, 10);

        KnowledgeGapService.GapSummary summary = gaps.stream()
                .filter(item -> item.query().equals("如何开通对象存储冷归档"))
                .findFirst().orElseThrow();
        assertThat(summary.occurrences()).isEqualTo(2);
        assertThat(summary.tenantCount()).isEqualTo(2);
        assertThat(summary.avgTopScore()).isEqualTo(0.21);

        KbGapQueryEntity latest = gapRepository
                .findByCreatedAtAfterOrderByCreatedAtDesc(Instant.now().minus(1, ChronoUnit.DAYS))
                .stream().filter(item -> item.getQueryText().startsWith("x")).findFirst().orElseThrow();
        assertThat(latest.getQueryText()).hasSize(512);
    }

    @Test
    void retrieverRecordsGapWhenNothingUsefulRecalled() {
        retriever.searchGlobal("zzgaptestunknownquery 完全不存在的知识主题", 3);

        List<KbGapQueryEntity> rows = gapRepository
                .findByCreatedAtAfterOrderByCreatedAtDesc(Instant.now().minus(1, ChronoUnit.HOURS));
        assertThat(rows).anyMatch(row -> row.getQueryText().contains("zzgaptestunknownquery"));
    }

    @Test
    void cleanupRemovesOnlyExpiredRows() {
        jdbcTemplate.update("insert into kb_gap_query(query_text, outcome, candidate_count, created_at) "
                        + "values (?, ?, ?, ?)",
                "过期缺口查询", KnowledgeGapService.OUTCOME_NO_RECALL, 0,
                Timestamp.from(Instant.now().minus(400, ChronoUnit.DAYS)));
        gapService.record("近期缺口查询", "cust-001",
                KnowledgeGapService.OUTCOME_NO_RECALL, 0, 0, "no_recall", "CUSTOMER");

        assertThat(gapService.cleanup()).isGreaterThanOrEqualTo(1);

        assertThat(gapRepository.findByCreatedAtAfterOrderByCreatedAtDesc(
                Instant.now().minus(1, ChronoUnit.DAYS)))
                .extracting(KbGapQueryEntity::getQueryText)
                .contains("近期缺口查询")
                .doesNotContain("过期缺口查询");
    }

    @Test
    void gapsEndpointRequiresManagePermission() throws Exception {
        mockMvc.perform(get("/api/knowledge/admin/gaps")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/knowledge/admin/gaps")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isForbidden());
    }
}
