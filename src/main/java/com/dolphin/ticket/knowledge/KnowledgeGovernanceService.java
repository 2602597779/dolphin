package com.dolphin.ticket.knowledge;

import com.dolphin.event.KnowledgeNotificationEvent;
import com.dolphin.identity.Principal;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识治理巡检:待审超时 + 已发布内容复审到期。
 *
 * <p>只负责发现与提醒,不自动归档/删除——内容下架是破坏性动作,保留人工确认。
 * 同一篇文章在 {@code remind-interval} 内只提醒一次(持久化 {@code review_reminded_at}),
 * 避免每小时巡检反复轰炸。
 */
@Service
public class KnowledgeGovernanceService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGovernanceService.class);

    public static final String KIND_PENDING_OVERDUE = "PENDING_REVIEW_OVERDUE";
    public static final String KIND_CONTENT_DUE = "CONTENT_REVIEW_DUE";

    private final KbArticleRepository articleRepository;
    private final KnowledgeProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditLogger auditLogger;
    private final Clock clock;

    public KnowledgeGovernanceService(KbArticleRepository articleRepository,
                                      KnowledgeProperties properties,
                                      ApplicationEventPublisher eventPublisher,
                                      AuditLogger auditLogger,
                                      Clock clock) {
        this.articleRepository = articleRepository;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    public record DueItem(String articleId, String title, String kind, String dueAt,
                          String author, String tenantId) {
    }

    /** 当前所有到期项(只读,供管理接口/巡检使用) */
    public List<DueItem> dueItems() {
        Instant now = clock.instant();
        KnowledgeProperties.Governance config = properties.getGovernance();
        List<DueItem> due = new ArrayList<>();

        for (KbArticleEntity article : articleRepository
                .findByStatusOrderByUpdatedAtDesc(KbArticleEntity.STATUS_PENDING_REVIEW)) {
            Instant submittedAt = article.getSubmittedAt();
            if (submittedAt == null) {
                continue;
            }
            Instant dueAt = submittedAt.plus(config.getReviewSla());
            if (!dueAt.isAfter(now)) {
                due.add(toItem(article, KIND_PENDING_OVERDUE, dueAt));
            }
        }
        for (KbArticleEntity article : articleRepository
                .findByStatusOrderByUpdatedAtDesc(KbArticleEntity.STATUS_PUBLISHED)) {
            Instant nextReviewAt = article.getNextReviewAt();
            if (nextReviewAt != null && !nextReviewAt.isAfter(now)) {
                due.add(toItem(article, KIND_CONTENT_DUE, nextReviewAt));
            }
        }
        return due;
    }

    /** 巡检并提醒到期项,返回本次实际提醒的条目 */
    public List<DueItem> remindDue() {
        KnowledgeProperties.Governance config = properties.getGovernance();
        Instant now = clock.instant();
        List<DueItem> reminded = new ArrayList<>();
        for (DueItem item : dueItems()) {
            KbArticleEntity article = articleRepository.findById(item.articleId()).orElse(null);
            if (article == null || !shouldRemind(article, now, config)) {
                continue;
            }
            String title = KIND_PENDING_OVERDUE.equals(item.kind())
                    ? "知识待审超时: " + article.getTitle()
                    : "知识复审到期: " + article.getTitle();
            sendQuietly(title, "articleId=" + article.getId()
                    + "\nkind=" + item.kind()
                    + "\ndueAt=" + item.dueAt()
                    + "\nauthor=" + article.getAuthor()
                    + "\n请处理(权限 KNOWLEDGE_REVIEW / KNOWLEDGE_MANAGE)。");
            article.markReviewReminded(now);
            articleRepository.save(article);
            auditLogger.log(article.getId(), "kb-governance-remind",
                    "kind=" + item.kind() + " dueAt=" + item.dueAt(), Principal.system());
            reminded.add(item);
        }
        return reminded;
    }

    private static boolean shouldRemind(KbArticleEntity article, Instant now,
                                        KnowledgeProperties.Governance config) {
        Instant remindedAt = article.getReviewRemindedAt();
        return remindedAt == null || remindedAt.plus(config.getRemindInterval()).isBefore(now);
    }

    private static DueItem toItem(KbArticleEntity article, String kind, Instant dueAt) {
        return new DueItem(article.getId(), article.getTitle(), kind, dueAt.toString(),
                article.getAuthor(), article.getTenantId());
    }

    private void sendQuietly(String title, String text) {
        try {
            eventPublisher.publishEvent(new KnowledgeNotificationEvent(title, text));
        } catch (Exception e) {
            log.warn("[kb] 治理提醒事件发布失败: {} - {}", title, e.getMessage());
        }
    }
}
