package com.dolphin.ticket.knowledge;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.rag.KeywordKnowledgeSearcher;
import com.dolphin.ticket.rag.KnowledgeFeedbackRanker;
import com.dolphin.ticket.rag.TicketRetriever;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 知识生命周期端到端回归(offline HashEmbedding + H2 内存库):
 * 草稿不召回 → 审核发布可召回 → 归档不可召回;租户/ACL 过滤;改版原子切换;反馈聚合。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-lifecycle;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-lifecycle-vector-store.json"
})
@ActiveProfiles("offline")
class KnowledgeLifecycleIntegrationTest {

    private static final Principal AGENT = Principal.operator("u-agent", "坐席", Role.AGENT, "team-ops");
    private static final Principal APPROVER = Principal.operator("u-approver", "审批", Role.APPROVER);
    private static final Principal CUSTOMER_A = Principal.customer("cust-001", "客户A");
    private static final Principal CUSTOMER_B = Principal.customer("cust-002", "客户B");

    @Autowired
    private KnowledgeArticleService articleService;
    @Autowired
    private KnowledgeAclService aclService;
    @Autowired
    private TicketRetriever retriever;
    @Autowired
    private KeywordKnowledgeSearcher keywordSearcher;
    @Autowired
    private KnowledgeFeedbackRanker feedbackRanker;

    @Test
    void draftIsNotSearchableUntilApprovedAndArchiveRemovesIt() {
        String content = "量子隧道重置流程:进入控制台选择量子隧道实例,点击重置并等待三分钟生效。";
        var draft = articleService.createDraft("cust-001", "量子隧道重置", content, "网络",
                List.of("量子"), KbArticleEntity.VISIBILITY_TENANT, List.of(),
                KbArticleEntity.SOURCE_MANUAL, null, AGENT);

        // 混合检索会召回其他共享关键词的已发布知识,这里只断言草稿本身不可见
        assertThat(search(content, CUSTOMER_A)).extracting(TicketRetriever.KnowledgeHit::articleId)
                .doesNotContain(draft.id());

        articleService.submit(draft.id(), AGENT);
        assertThat(search(content, CUSTOMER_A)).extracting(TicketRetriever.KnowledgeHit::articleId)
                .doesNotContain(draft.id());

        articleService.approve(draft.id(), APPROVER);
        assertThat(search(content, CUSTOMER_A)).extracting(TicketRetriever.KnowledgeHit::articleId)
                .contains(draft.id());

        articleService.archive(draft.id(), Principal.operator("u-admin", "管理员", Role.ADMIN));
        assertThat(search(content, CUSTOMER_A)).extracting(TicketRetriever.KnowledgeHit::articleId)
                .doesNotContain(draft.id());
    }

    @Test
    void keywordRecallOnlyScansPublishedVersion() {
        String content = "keywordprefilter 专属词验证:草稿阶段的 chunk 不应进入关键词召回候选集。";
        var draft = articleService.createDraft("cust-001", "关键词预过滤", content, "检索",
                List.of(), KbArticleEntity.VISIBILITY_TENANT, List.of(),
                KbArticleEntity.SOURCE_MANUAL, null, AGENT);

        assertThat(keywordSearcher.search("keywordprefilter")).isEmpty();

        articleService.submit(draft.id(), AGENT);
        articleService.approve(draft.id(), APPROVER);

        assertThat(keywordSearcher.search("keywordprefilter"))
                .extracting(hit -> hit.chunk().getArticleId())
                .contains(draft.id());
    }

    @Test
    void negativeFeedbackLowersArticleRankingFactor() {
        var article = publish("反馈回流验证:这篇文章用于验证差评会把排序因子降到 1 以下。",
                "反馈回流", "cust-001", KbArticleEntity.VISIBILITY_TENANT, List.of());
        for (int i = 0; i < 3; i++) {
            articleService.feedback(article.id(), false, "不准确", null, AGENT);
        }

        assertThat(feedbackRanker.factors(List.of(article.id())).get(article.id()))
                .isLessThan(1.0);
    }

    @Test
    void tenantIsolationAppliesToSearch() {
        String content = "租户隔离验证:只有客户A可见的专属迁移方案说明文档。";
        publish(content, "租户隔离", "cust-001", KbArticleEntity.VISIBILITY_TENANT, List.of());

        assertThat(search(content, CUSTOMER_A)).isNotEmpty();
        assertThat(search(content, CUSTOMER_B)).isEmpty();
    }

    @Test
    void restrictedAclRequiresMatchingRole() {
        String content = "受限知识验证:仅客服坐席角色可见的内部排障手册。";
        var draft = publish(content, "受限排障手册", "cust-001",
                KbArticleEntity.VISIBILITY_RESTRICTED,
                List.of(new KnowledgeAclService.AclEntry("ROLE", "AGENT")));

        assertThat(search(content, CUSTOMER_A)).isEmpty();
        assertThat(search(content, AGENT)).extracting(TicketRetriever.KnowledgeHit::articleId)
                .contains(draft.id());
    }

    @Test
    void editingPublishedArticleKeepsOldVersionUntilNewApproved() {
        String oldContent = "旧版本知识:数据库连接池耗尽的排查与恢复步骤说明。";
        var draft = publish(oldContent, "连接池排障", "cust-001",
                KbArticleEntity.VISIBILITY_TENANT, List.of());

        String newContent = "新版本知识:连接池耗尽改为先扩容实例再重启应用的完整步骤。";
        articleService.updateDraft(draft.id(), "连接池排障 v2", newContent, "数据库",
                List.of(), KbArticleEntity.VISIBILITY_TENANT, List.of(), AGENT);

        // 新版本未发布:旧版本仍可检索,新版本(version=2)不可检索
        assertThat(search(oldContent, CUSTOMER_A)).isNotEmpty();
        assertThat(search(newContent, CUSTOMER_A)).noneMatch(hit -> hit.version() > 1);

        articleService.submit(draft.id(), AGENT);
        articleService.approve(draft.id(), APPROVER);

        assertThat(search(oldContent, CUSTOMER_A))
                .noneMatch(hit -> hit.snippet().contains("旧版本知识"));
        assertThat(search(newContent, CUSTOMER_A))
                .anyMatch(hit -> hit.snippet().contains("新版本知识"));
    }

    @Test
    void feedbackAggregatesHelpfulRate() {
        String content = "反馈验证知识:对象存储跨地域复制的配置步骤与费用说明。";
        var draft = publish(content, "跨地域复制", "cust-001",
                KbArticleEntity.VISIBILITY_TENANT, List.of());

        articleService.feedback(draft.id(), true, "很有用", null, CUSTOMER_A);
        var summary = articleService.feedback(draft.id(), false, "步骤缺失", null, CUSTOMER_A);

        assertThat(summary.samples()).isEqualTo(2);
        assertThat(summary.helpful()).isEqualTo(1);
        assertThat(summary.helpfulRatePct()).isEqualTo(50.0);
    }

    @Test
    void invalidTransitionsAreRejected() {
        String content = "状态机验证知识:未提交的草稿不能直接归档或发布。";
        var draft = articleService.createDraft("cust-001", "状态机", content, "测试",
                List.of(), KbArticleEntity.VISIBILITY_TENANT, List.of(),
                KbArticleEntity.SOURCE_MANUAL, null, AGENT);

        assertThatThrownBy(() -> articleService.approve(draft.id(), APPROVER))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> articleService.archive(draft.id(), APPROVER))
                .isInstanceOf(IllegalStateException.class);
    }

    private KnowledgeArticleService.ArticleView publish(String content, String title, String tenantId,
                                                        String visibility,
                                                        List<KnowledgeAclService.AclEntry> acl) {
        var draft = articleService.createDraft(tenantId, title, content, "测试",
                List.of(), visibility, acl, KbArticleEntity.SOURCE_MANUAL, null, AGENT);
        articleService.submit(draft.id(), AGENT);
        return articleService.approve(draft.id(), APPROVER);
    }

    private List<TicketRetriever.KnowledgeHit> search(String query, Principal principal) {
        return retriever.search(query, 5, principal);
    }
}
