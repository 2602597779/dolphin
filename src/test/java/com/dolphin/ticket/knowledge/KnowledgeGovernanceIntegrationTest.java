package com.dolphin.ticket.knowledge;

import com.dolphin.identity.OperatorSeeder;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 知识治理回归:发布设置复审时间、复审顺延、待审超时/复审到期发现与提醒去重。 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-governance;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-governance-vector-store.json",
        "dolphin.knowledge.governance.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class KnowledgeGovernanceIntegrationTest {

    private static final Principal AGENT = Principal.operator("u-agent", "坐席", Role.AGENT, "team-ops");
    private static final Principal APPROVER = Principal.operator("u-approver", "审批", Role.APPROVER);

    @Autowired
    private KnowledgeArticleService articleService;
    @Autowired
    private KnowledgeGovernanceService governanceService;
    @Autowired
    private KbArticleRepository articleRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private MockMvc mockMvc;

    @Test
    void publishSetsNextReviewAndRefreshExtendsIt() {
        var view = publish("复审周期验证:发布时应写入下次复审时间。");
        KbArticleEntity article = articleRepository.findById(view.id()).orElseThrow();
        assertThat(article.getNextReviewAt()).isAfter(Instant.now());

        jdbcTemplate.update("update kb_article set next_review_at = ? where id = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)), view.id());

        var refreshed = articleService.refreshReview(view.id(), AGENT);
        KbArticleEntity afterRefresh = articleRepository.findById(refreshed.id()).orElseThrow();
        assertThat(afterRefresh.getNextReviewAt()).isAfter(Instant.now());
        assertThat(afterRefresh.getReviewRemindedAt()).isNull();
    }

    @Test
    void expiredContentIsDueAndReminderIsDeduplicated() {
        var view = publish("内容复审到期验证:到期后应出现在治理清单并提醒一次。");
        jdbcTemplate.update("update kb_article set next_review_at = ?, review_reminded_at = null "
                        + "where id = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)), view.id());

        List<KnowledgeGovernanceService.DueItem> due = governanceService.dueItems();
        assertThat(due).extracting(KnowledgeGovernanceService.DueItem::articleId)
                .contains(view.id());
        assertThat(due).filteredOn(item -> item.articleId().equals(view.id()))
                .extracting(KnowledgeGovernanceService.DueItem::kind)
                .containsExactly(KnowledgeGovernanceService.KIND_CONTENT_DUE);

        assertThat(governanceService.remindDue()).extracting(KnowledgeGovernanceService.DueItem::articleId)
                .contains(view.id());
        assertThat(governanceService.remindDue()).isEmpty();
    }

    @Test
    void pendingReviewOverdueIsDue() {
        String content = "待审超时验证:提交后超过 SLA 未审核应进入治理清单。";
        var draft = articleService.createDraft("cust-001", "待审超时", content, "流程",
                List.of(), KbArticleEntity.VISIBILITY_TENANT, List.of(),
                KbArticleEntity.SOURCE_MANUAL, null, AGENT);
        articleService.submit(draft.id(), AGENT);
        jdbcTemplate.update("update kb_article set submitted_at = ?, review_reminded_at = null "
                        + "where id = ?",
                Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)), draft.id());

        assertThat(governanceService.dueItems())
                .filteredOn(item -> item.articleId().equals(draft.id()))
                .extracting(KnowledgeGovernanceService.DueItem::kind)
                .containsExactly(KnowledgeGovernanceService.KIND_PENDING_OVERDUE);
    }

    @Test
    void adminEndpointsExposeReviewDueAndRefresh() throws Exception {
        mockMvc.perform(get("/api/knowledge/admin/review-due")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/knowledge/admin/review-due")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isForbidden());

        var view = publish("复审接口验证:管理员可对已发布文章执行复审确认。");
        mockMvc.perform(post("/api/knowledge/articles/" + view.id() + "/refresh-review")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());
    }

    private KnowledgeArticleService.ArticleView publish(String content) {
        var draft = articleService.createDraft("cust-001", "治理验证", content, "流程",
                List.of(), KbArticleEntity.VISIBILITY_TENANT, List.of(),
                KbArticleEntity.SOURCE_MANUAL, null, AGENT);
        articleService.submit(draft.id(), AGENT);
        return articleService.approve(draft.id(), APPROVER);
    }
}
