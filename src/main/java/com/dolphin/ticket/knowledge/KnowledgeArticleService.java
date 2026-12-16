package com.dolphin.ticket.knowledge;

import com.dolphin.event.KnowledgeNotificationEvent;
import com.dolphin.identity.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionRepository;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import com.dolphin.ticket.knowledge.repo.KbFeedbackEntity;
import com.dolphin.ticket.knowledge.repo.KbFeedbackRepository;
import com.dolphin.ticket.knowledge.repo.KbIndexOutboxEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 知识文章生命周期服务:草稿 → 待审 → 发布 → 归档,含版本、ACL、索引切换与反馈。
 *
 * <p>发布是唯一写向量库的入口;改稿只生成新版本,旧版本继续可检索,审核通过后原子切换。
 * 所有状态变更都做前置校验,非法流转抛 {@link IllegalStateException}(Controller 映射 409)。
 */
@Service
public class KnowledgeArticleService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeArticleService.class);

    /** 对外常量:Controller 不直接依赖 repo 包(R1 架构规则) */
    public static final String VISIBILITY_GLOBAL = KbArticleEntity.VISIBILITY_GLOBAL;
    public static final String VISIBILITY_TENANT = KbArticleEntity.VISIBILITY_TENANT;
    public static final String VISIBILITY_RESTRICTED = KbArticleEntity.VISIBILITY_RESTRICTED;
    public static final String SOURCE_MANUAL = KbArticleEntity.SOURCE_MANUAL;

    private final KbArticleRepository articleRepository;
    private final KbArticleVersionRepository versionRepository;
    private final KbChunkRepository chunkRepository;
    private final KbFeedbackRepository feedbackRepository;
    private final KnowledgeCleaner cleaner;
    private final MarkdownChunker chunker;
    private final KnowledgeIndexer indexer;
    private final KnowledgeIndexOutboxService indexOutbox;
    private final KnowledgeAclService aclService;
    private final KnowledgeProperties properties;
    private final AuditLogger auditLogger;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public KnowledgeArticleService(KbArticleRepository articleRepository,
                                   KbArticleVersionRepository versionRepository,
                                   KbChunkRepository chunkRepository,
                                   KbFeedbackRepository feedbackRepository,
                                   KnowledgeCleaner cleaner, MarkdownChunker chunker,
                                   KnowledgeIndexer indexer, KnowledgeIndexOutboxService indexOutbox,
                                   KnowledgeAclService aclService,
                                   KnowledgeProperties properties, AuditLogger auditLogger,
                                   ApplicationEventPublisher eventPublisher, Clock clock) {
        this.articleRepository = articleRepository;
        this.versionRepository = versionRepository;
        this.chunkRepository = chunkRepository;
        this.feedbackRepository = feedbackRepository;
        this.cleaner = cleaner;
        this.chunker = chunker;
        this.indexer = indexer;
        this.indexOutbox = indexOutbox;
        this.aclService = aclService;
        this.properties = properties;
        this.auditLogger = auditLogger;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    // ---- 视图 ----

    public record ArticleView(String id, String tenantId, String title, String category,
                              List<String> tags, String status, int version, Integer publishedVersion,
                              String source, String sourceTicketId, String author, String reviewer,
                              String visibility, List<KnowledgeAclService.AclEntry> acl,
                              String updatedAt) {
    }

    public record VersionView(int version, String title, String status, String changeNote,
                              String createdBy, String createdAt) {
    }

    public record FeedbackSummary(long samples, long helpful, double helpfulRatePct) {
    }

    public record ArticleDetail(ArticleView article, String content,
                                List<VersionView> versions, FeedbackSummary feedback) {
    }

    // ---- 创建/编辑 ----

    /** 新建草稿(手工/上传流水线/工单沉淀共用) */
    @Transactional
    public ArticleView createDraft(String tenantId, String title, String content, String category,
                                   List<String> tags, String visibility, List<KnowledgeAclService.AclEntry> acl,
                                   String source, String sourceTicketId, Principal principal) {
        String cleaned = cleaner.clean(content, null);
        List<MarkdownChunker.Chunk> chunks = chunker.chunk(cleaned);
        Instant now = clock.instant();
        String id = "kb-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String author = principal == null ? "system" : principal.id();
        String normalizedVisibility = normalizeVisibility(visibility);
        if (KbArticleEntity.VISIBILITY_TENANT.equals(normalizedVisibility)
                && (tenantId == null || tenantId.isBlank())) {
            throw new IllegalArgumentException("TENANT 可见性必须指定 tenantId");
        }
        KbArticleEntity article = new KbArticleEntity(id, tenantId,
                title == null || title.isBlank() ? deriveTitle(cleaned) : title.trim(),
                category, joinTags(tags), source == null ? KbArticleEntity.SOURCE_MANUAL : source,
                sourceTicketId, author, normalizedVisibility, now);
        articleRepository.save(article);
        saveVersion(article, cleaned, "初始版本", author, now);
        replaceChunks(article, chunks, now);
        if (KbArticleEntity.VISIBILITY_RESTRICTED.equals(article.getVisibility())) {
            aclService.replaceAcl(id, acl);
        }
        auditLogger.log(id, "kb-create", "title=" + article.getTitle() + " source=" + article.getSource(),
                principal);
        return toView(article);
    }

    /** 编辑:生成新版本;已发布文章的旧版本继续可检索,直到新版本审核通过 */
    @Transactional
    public ArticleView updateDraft(String articleId, String title, String content, String category,
                                   List<String> tags, String visibility,
                                   List<KnowledgeAclService.AclEntry> acl, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        requireAuthorOrAdmin(article, principal);
        if (KbArticleEntity.STATUS_ARCHIVED.equals(article.getStatus())) {
            throw new IllegalStateException("已归档文章需先恢复为草稿");
        }
        String cleaned = cleaner.clean(content, null);
        List<MarkdownChunker.Chunk> chunks = chunker.chunk(cleaned);
        Instant now = clock.instant();
        article.startNewVersion(now);
        if (title != null && !title.isBlank()) {
            article.setTitle(title.trim());
        }
        article.setCategory(category);
        article.setTags(joinTags(tags));
        if (visibility != null && !visibility.isBlank()) {
            article.setVisibility(normalizeVisibility(visibility));
        }
        articleRepository.save(article);
        saveVersion(article, cleaned, "编辑更新", principal == null ? "system" : principal.id(), now);
        replaceChunks(article, chunks, now);
        if (KbArticleEntity.VISIBILITY_RESTRICTED.equals(article.getVisibility())) {
            aclService.replaceAcl(articleId, acl);
        } else {
            aclService.replaceAcl(articleId, List.of());
        }
        auditLogger.log(articleId, "kb-update", "version=" + article.getVersion(), principal);
        return toView(article);
    }

    // ---- 状态流转 ----

    @Transactional
    public ArticleView submit(String articleId, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        requireAuthorOrAdmin(article, principal);
        if (!KbArticleEntity.STATUS_DRAFT.equals(article.getStatus())) {
            throw new IllegalStateException("只有草稿可以提交审核,当前状态: " + article.getStatus());
        }
        article.submit(clock.instant());
        articleRepository.save(article);
        versionRepository.findByArticleIdAndVersion(articleId, article.getVersion())
                .ifPresent(v -> {
                    v.setStatus(KbArticleEntity.STATUS_PENDING_REVIEW);
                    versionRepository.save(v);
                });
        auditLogger.log(articleId, "kb-submit", "version=" + article.getVersion(), principal);
        if (properties.getGovernance().isNotifyOnSubmit()) {
            notifyAfterCommit("知识待审: " + article.getTitle(),
                    "articleId=" + articleId + "\nversion=" + article.getVersion()
                            + "\nauthor=" + article.getAuthor()
                            + "\n请审核(权限 KNOWLEDGE_REVIEW)。");
        }
        return toView(article);
    }

    /** 审核通过并发布:索引当前版本 → 切换 publishedVersion → 删除旧版本索引 */
    @Transactional
    public ArticleView approve(String articleId, Principal reviewer) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_PENDING_REVIEW.equals(article.getStatus())) {
            throw new IllegalStateException("只有待审文章可以发布,当前状态: " + article.getStatus());
        }
        KbArticleVersionEntity version = versionRepository
                .findByArticleIdAndVersion(articleId, article.getVersion())
                .orElseThrow(() -> new IllegalStateException("文章版本不存在"));
        Integer previous = article.getPublishedVersion();
        version.setStatus(KbArticleEntity.STATUS_PUBLISHED);
        versionRepository.save(version);
        Instant now = clock.instant();
        article.publish(reviewer == null ? "system" : reviewer.id(), now,
                now.plus(properties.getGovernance().getReviewInterval()));
        articleRepository.save(article);
        List<Long> outboxIds = new ArrayList<>();
        outboxIds.add(indexOutbox.enqueue(KbIndexOutboxEntity.OP_PUBLISH,
                articleId, article.getVersion()));
        if (previous != null && previous != article.getVersion()) {
            outboxIds.add(indexOutbox.enqueue(KbIndexOutboxEntity.OP_REMOVE, articleId, previous));
        }
        indexOutbox.dispatchAfterCommit(outboxIds);
        auditLogger.log(articleId, "kb-publish",
                "version=" + article.getVersion() + " index=queued", reviewer);
        notifyAfterCommit("知识已发布: " + article.getTitle(),
                "articleId=" + articleId + "\nversion=" + article.getVersion()
                        + "\nreviewer=" + (reviewer == null ? "system" : reviewer.id())
                        + "\nnextReviewAt=" + article.getNextReviewAt());
        return toView(article);
    }

    @Transactional
    public ArticleView reject(String articleId, String note, Principal reviewer) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_PENDING_REVIEW.equals(article.getStatus())) {
            throw new IllegalStateException("只有待审文章可以驳回,当前状态: " + article.getStatus());
        }
        article.reject(clock.instant());
        articleRepository.save(article);
        versionRepository.findByArticleIdAndVersion(articleId, article.getVersion())
                .ifPresent(v -> {
                    v.setStatus(KbArticleEntity.STATUS_DRAFT);
                    versionRepository.save(v);
                });
        auditLogger.log(articleId, "kb-reject", "note=" + (note == null ? "" : note), reviewer);
        notifyAfterCommit("知识被驳回: " + article.getTitle(),
                "articleId=" + articleId + "\nversion=" + article.getVersion()
                        + "\nnote=" + (note == null ? "" : note));
        return toView(article);
    }

    @Transactional
    public ArticleView archive(String articleId, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new IllegalStateException("只有已发布文章可以归档,当前状态: " + article.getStatus());
        }
        Integer published = article.getPublishedVersion();
        article.archive(clock.instant());
        articleRepository.save(article);
        if (published != null) {
            indexOutbox.enqueueAndDispatch(KbIndexOutboxEntity.OP_REMOVE, articleId, published);
        }
        auditLogger.log(articleId, "kb-archive", "version=" + published, principal);
        return toView(article);
    }

    /** 复审确认:已发布文章顺延到下一个复审周期 */
    @Transactional
    public ArticleView refreshReview(String articleId, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new IllegalStateException("只有已发布文章可以复审确认,当前状态: " + article.getStatus());
        }
        Instant now = clock.instant();
        article.refreshReview(now, now.plus(properties.getGovernance().getReviewInterval()));
        articleRepository.save(article);
        auditLogger.log(articleId, "kb-review-refresh", "nextReviewAt=" + article.getNextReviewAt(),
                principal);
        return toView(article);
    }

    @Transactional
    public ArticleView restore(String articleId, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_ARCHIVED.equals(article.getStatus())) {
            throw new IllegalStateException("只有已归档文章可以恢复,当前状态: " + article.getStatus());
        }
        article.restore(clock.instant());
        articleRepository.save(article);
        auditLogger.log(articleId, "kb-restore", "version=" + article.getVersion(), principal);
        return toView(article);
    }

    // ---- 查询 ----

    public Optional<ArticleDetail> detail(String articleId, Principal principal) {
        return articleRepository.findById(articleId)
                .filter(article -> canView(article, principal))
                .map(article -> {
                    // 读者看到当前发布版本;作者/审核人/ADMIN 看到工作版本(草稿/待审)
                    int visibleVersion = canViewWorkingVersion(article, principal) || article.getPublishedVersion() == null
                            ? article.getVersion() : article.getPublishedVersion();
                    KbArticleVersionEntity version = versionRepository
                            .findByArticleIdAndVersion(articleId, visibleVersion).orElse(null);
                    List<VersionView> versions = versionRepository
                            .findByArticleIdOrderByVersionDesc(articleId).stream()
                            .map(v -> new VersionView(v.getVersion(), v.getTitle(), v.getStatus(),
                                    v.getChangeNote(), v.getCreatedBy(), v.getCreatedAt().toString()))
                            .toList();
                    return new ArticleDetail(toView(article),
                            version == null ? "" : version.getContent(), versions, feedback(articleId));
                });
    }

    /** 列表:先按状态/租户粗筛,再按 ACL/作者过滤;limit 上限 100 */
    public List<ArticleView> list(Principal principal, String status, String category,
                                  String tenantId, String query, int limit) {
        List<KbArticleEntity> candidates = status != null && !status.isBlank()
                ? articleRepository.findByStatusOrderByUpdatedAtDesc(status)
                : articleRepository.findAll();
        String q = query == null ? "" : query.trim().toLowerCase();
        return candidates.stream()
                .filter(article -> tenantId == null || tenantId.isBlank()
                        || article.getTenantId() == null || tenantId.equals(article.getTenantId()))
                .filter(article -> canView(article, principal))
                .filter(article -> category == null || category.isBlank()
                        || category.equals(article.getCategory()))
                .filter(article -> q.isEmpty() || article.getTitle().toLowerCase().contains(q))
                .sorted((a, b) -> b.getUpdatedAt().compareTo(a.getUpdatedAt()))
                .limit(Math.max(1, Math.min(limit, 100)))
                .map(this::toView)
                .toList();
    }

    /** 反馈:按当前发布版本记录 */
    @Transactional
    public FeedbackSummary feedback(String articleId, boolean helpful, String comment,
                                    String ticketId, Principal principal) {
        KbArticleEntity article = requireArticle(articleId);
        if (!KbArticleEntity.STATUS_PUBLISHED.equals(article.getStatus())
                || article.getPublishedVersion() == null) {
            throw new IllegalStateException("只有已发布文章可以反馈");
        }
        feedbackRepository.save(new KbFeedbackEntity(articleId, article.getPublishedVersion(),
                ticketId, helpful, comment, principal == null ? "anonymous" : principal.id(),
                clock.instant()));
        return feedback(articleId);
    }

    public FeedbackSummary feedback(String articleId) {
        long samples = feedbackRepository.countByArticleId(articleId);
        long helpful = feedbackRepository.countByArticleIdAndHelpfulTrue(articleId);
        double rate = samples == 0 ? 0.0 : Math.round(helpful * 1000.0 / samples) / 10.0;
        return new FeedbackSummary(samples, helpful, rate);
    }

    // ---- 工单沉淀 / 种子 ----

    /**
     * 工单结单沉淀:只生成草稿,不进向量库;失败不阻断结单。
     *
     * <p>本方法由图线程直接调用(无外层事务),而 {@link #createDraft} 是同类自调用,
     * 代理不生效;因此在入口处显式开启事务,保证 JPA flush 有 EntityManager 可用。
     */
    @Transactional
    public Optional<ArticleView> createDraftFromTicket(String ticketId, String title, String content,
                                                       String tenantId) {
        if (!properties.isAutoDraftFromTickets() || content == null || content.isBlank()) {
            return Optional.empty();
        }
        if (articleRepository.existsBySourceTicketId(ticketId)) {
            log.debug("[kb] 工单已沉淀过草稿,跳过重复创建 ticketId={}", ticketId);
            return Optional.empty();
        }
        try {
            String visibility = tenantId == null || tenantId.isBlank()
                    ? KbArticleEntity.VISIBILITY_GLOBAL : KbArticleEntity.VISIBILITY_TENANT;
            return Optional.of(createDraft(tenantId, title, content, "工单沉淀", List.of("ticket"),
                    visibility, List.of(), KbArticleEntity.SOURCE_TICKET,
                    ticketId, Principal.system()));
        } catch (Exception e) {
            log.warn("[kb] 工单结单沉淀草稿失败 ticketId={}: {}", ticketId, e.getMessage());
            return Optional.empty();
        }
    }

    /** 种子知识:不存在才创建并直接发布(全局可见) */
    @Transactional
    public void seedPublished(String articleId, String title, String content, String category) {
        if (articleRepository.existsById(articleId)) {
            return;
        }
        String cleaned = cleaner.clean(content, null);
        List<MarkdownChunker.Chunk> chunks = chunker.chunk(cleaned);
        Instant now = clock.instant();
        KbArticleEntity article = new KbArticleEntity(articleId, null, title, category, "seed",
                KbArticleEntity.SOURCE_SEED, null, "system", KbArticleEntity.VISIBILITY_GLOBAL, now);
        articleRepository.save(article);
        KbArticleVersionEntity version = saveVersion(article, cleaned, "种子知识", "system", now);
        replaceChunks(article, chunks, now);
        version.setStatus(KbArticleEntity.STATUS_PUBLISHED);
        versionRepository.save(version);
        article.publish("system", now, now.plus(properties.getGovernance().getReviewInterval()));
        articleRepository.save(article);
        indexOutbox.enqueueAndDispatch(KbIndexOutboxEntity.OP_PUBLISH, article.getId(), version.getVersion());
    }

    /** 全量重建:按版本正文重新分块并索引所有已发布文章 */
    @Transactional
    public int reindexAll() {
        List<KbArticleEntity> published = articleRepository.findByStatusOrderByUpdatedAtDesc(
                KbArticleEntity.STATUS_PUBLISHED);
        int total = 0;
        for (KbArticleEntity article : published) {
            Integer versionNo = article.getPublishedVersion();
            if (versionNo == null) {
                continue;
            }
            KbArticleVersionEntity version = versionRepository
                    .findByArticleIdAndVersion(article.getId(), versionNo).orElse(null);
            if (version == null) {
                continue;
            }
            indexer.removeArticle(article.getId());
            List<MarkdownChunker.Chunk> chunks = chunker.chunk(version.getContent());
            replaceChunks(article, chunks, clock.instant());
            total += indexer.index(article, version);
        }
        return total;
    }

    // ---- 内部 ----

    /** 事务提交后再发通知,避免回滚时误发;通知失败不影响主流程 */
    private void notifyAfterCommit(String title, String text) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(title, text);
                }
            });
        } else {
            publish(title, text);
        }
    }

    private void publish(String title, String text) {
        try {
            eventPublisher.publishEvent(new KnowledgeNotificationEvent(title, text));
        } catch (Exception e) {
            log.warn("[kb] 知识通知事件发布失败: {} - {}", title, e.getMessage());
        }
    }

    private KbArticleVersionEntity saveVersion(KbArticleEntity article, String content,
                                               String note, String actor, Instant now) {
        KbArticleVersionEntity version = new KbArticleVersionEntity(article.getId(),
                article.getVersion(), article.getTitle(), content, article.getStatus(), note, actor, now);
        return versionRepository.save(version);
    }

    private void replaceChunks(KbArticleEntity article, List<MarkdownChunker.Chunk> chunks, Instant now) {
        chunkRepository.deleteByArticleIdAndVersion(article.getId(), article.getVersion());
        Set<String> seen = new HashSet<>();
        List<KbChunkEntity> rows = new ArrayList<>();
        int index = 0;
        for (MarkdownChunker.Chunk chunk : chunks) {
            String hash = sha256(chunk.text());
            if (!seen.add(hash)) {
                continue;
            }
            String chunkId = "kb:" + article.getId() + ":v" + article.getVersion() + ":" + index;
            rows.add(new KbChunkEntity(article.getId(), article.getVersion(), index, chunkId,
                    chunk.headingPath(), chunk.tokenCount(), hash, chunk.text(), now));
            index++;
        }
        chunkRepository.saveAll(rows);
    }

    private boolean canView(KbArticleEntity article, Principal principal) {
        if (principal == null) {
            return false;
        }
        if (principal.isSystem() || principal.role() == com.dolphin.identity.Role.ADMIN) {
            return true;
        }
        if (canViewWorkingVersion(article, principal)) {
            return true;
        }
        // 已发布过且未归档:即使正在改稿,读者仍可看到当前发布版本
        if (article.getPublishedVersion() != null
                && !KbArticleEntity.STATUS_ARCHIVED.equals(article.getStatus())) {
            return aclService.canRead(article, principal);
        }
        return false;
    }

    /** 作者/审核人/ADMIN 可查看工作版本(草稿或待审内容) */
    private boolean canViewWorkingVersion(KbArticleEntity article, Principal principal) {
        if (principal.isSystem() || principal.role() == com.dolphin.identity.Role.ADMIN) {
            return true;
        }
        if (KbArticleEntity.STATUS_PENDING_REVIEW.equals(article.getStatus())
                && principal.role() == com.dolphin.identity.Role.APPROVER) {
            return true;
        }
        return principal.id() != null && (principal.id().equals(article.getAuthor())
                || principal.id().equals(article.getReviewer()));
    }

    private KbArticleEntity requireArticle(String articleId) {
        return articleRepository.findById(articleId)
                .orElseThrow(() -> new IllegalArgumentException("文章不存在: " + articleId));
    }

    private void requireAuthorOrAdmin(KbArticleEntity article, Principal principal) {
        if (principal == null) {
            throw new IllegalStateException("缺少操作主体");
        }
        if (principal.isSystem() || principal.role() == com.dolphin.identity.Role.ADMIN) {
            return;
        }
        if (!principal.id().equals(article.getAuthor())) {
            throw new IllegalStateException("只有作者本人或 ADMIN 可以编辑/提交");
        }
    }

    private ArticleView toView(KbArticleEntity article) {
        return new ArticleView(article.getId(), article.getTenantId(), article.getTitle(),
                article.getCategory(), splitTags(article.getTags()), article.getStatus(),
                article.getVersion(), article.getPublishedVersion(), article.getSource(),
                article.getSourceTicketId(), article.getAuthor(), article.getReviewer(),
                article.getVisibility(), aclService.entries(article.getId()),
                article.getUpdatedAt().toString());
    }

    private static String normalizeVisibility(String visibility) {
        if (visibility == null || visibility.isBlank()) {
            return KbArticleEntity.VISIBILITY_TENANT;
        }
        String upper = visibility.trim().toUpperCase();
        if (!List.of(KbArticleEntity.VISIBILITY_GLOBAL, KbArticleEntity.VISIBILITY_TENANT,
                KbArticleEntity.VISIBILITY_RESTRICTED).contains(upper)) {
            throw new IllegalArgumentException("visibility 须为 GLOBAL/TENANT/RESTRICTED");
        }
        return upper;
    }

    private static String deriveTitle(String content) {
        String oneLine = content.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 80 ? oneLine : oneLine.substring(0, 80) + "...";
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        String joined = tags.stream().filter(t -> t != null && !t.isBlank())
                .map(String::trim).distinct().collect(Collectors.joining(","));
        return joined.isBlank() ? null : joined;
    }

    private static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return Arrays.stream(tags.split(",")).map(String::trim).filter(t -> !t.isEmpty()).toList();
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
