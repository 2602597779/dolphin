package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionRepository;
import com.dolphin.ticket.knowledge.repo.KbIndexOutboxEntity;
import com.dolphin.ticket.knowledge.repo.KbIndexOutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 索引 outbox:发布/归档事务只落待办,向量写入在提交后执行,失败可重试。
 *
 * <p>为什么需要:向量写入依赖 embedding 与外部向量库,把它放进发布事务会带来两个问题——
 * 外部依赖故障导致发布整体失败;长耗时调用长时间持有数据库事务。outbox 把「业务状态提交」
 * 与「派生索引写入」拆开:
 * <ul>
 *   <li>事务内只写 {@code kb_index_outbox}(PENDING),与文章状态同事务提交;</li>
 *   <li>提交后立即尽力消费一次(正常路径检索立即可见),失败不抛给调用方;</li>
 *   <li>{@link KnowledgeIndexOutboxJob} 周期消费 PENDING,支持退避重试与终态 FAILED;</li>
 *   <li>条件更新抢占 PROCESSING,多实例下同一行只会被一个实例处理。</li>
 * </ul>
 *
 * <p>诚实边界:提交后的立即消费仍在请求线程上,正常路径的延迟没有消失;
 * 本实现解决的是「失败不再回滚发布、可重试、可观测」。异步化只需去掉 afterCommit 里的立即消费。
 */
@Service
public class KnowledgeIndexOutboxService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexOutboxService.class);

    private final KbIndexOutboxRepository outboxRepository;
    private final KbArticleRepository articleRepository;
    private final KbArticleVersionRepository versionRepository;
    private final KnowledgeIndexer indexer;
    private final KnowledgeProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public KnowledgeIndexOutboxService(KbIndexOutboxRepository outboxRepository,
                                       KbArticleRepository articleRepository,
                                       KbArticleVersionRepository versionRepository,
                                       KnowledgeIndexer indexer,
                                       KnowledgeProperties properties,
                                       Clock clock,
                                       MeterRegistry meterRegistry,
                                       PlatformTransactionManager transactionManager) {
        this.outboxRepository = outboxRepository;
        this.articleRepository = articleRepository;
        this.versionRepository = versionRepository;
        this.indexer = indexer;
        this.properties = properties;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Gauge.builder("kb.index.outbox.pending", outboxRepository,
                        repository -> repository.countByStatus(KbIndexOutboxEntity.STATUS_PENDING))
                .description("待消费的索引 outbox 行数")
                .register(meterRegistry);
    }

    /** 事务内落一条待办,返回行 ID */
    public Long enqueue(String operation, String articleId, int version) {
        return outboxRepository.save(new KbIndexOutboxEntity(operation, articleId, version, clock.instant()))
                .getId();
    }

    /** 落一条待办并在事务提交后立即尝试消费(失败留给定时任务重试) */
    public void enqueueAndDispatch(String operation, String articleId, int version) {
        Long id = enqueue(operation, articleId, version);
        dispatchAfterCommit(List.of(id));
    }

    /** 多个待办按给定顺序在提交后消费(先发布新版本,再删除旧版本) */
    public void dispatchAfterCommit(List<Long> outboxIds) {
        if (outboxIds == null || outboxIds.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(outboxIds);
                }
            });
        } else {
            dispatch(outboxIds);
        }
    }

    /**
     * 消费指定待办(按顺序);每行独立事务,单行失败不影响后续行。
     *
     * <p>afterCommit/定时任务调用时当前线程没有事务,这里显式开启 REQUIRES_NEW;
     * 行级事务也避免一条坏数据把整批回滚。
     */
    public int dispatch(List<Long> outboxIds) {
        int processed = 0;
        for (Long id : outboxIds) {
            if (id == null) {
                continue;
            }
            Integer consumed = transactionTemplate.execute(status -> dispatchOne(id));
            if (consumed != null && consumed > 0) {
                processed += consumed;
            }
        }
        return processed;
    }

    private int dispatchOne(Long id) {
        KbIndexOutboxEntity entity = outboxRepository.findById(id).orElse(null);
        if (entity == null || !KbIndexOutboxEntity.STATUS_PENDING.equals(entity.getStatus())) {
            return 0;
        }
        Instant now = clock.instant();
        if (outboxRepository.markStatus(id, KbIndexOutboxEntity.STATUS_PENDING,
                KbIndexOutboxEntity.STATUS_PROCESSING, now) != 1) {
            return 0;
        }
        try {
            process(entity);
            outboxRepository.markStatus(id, KbIndexOutboxEntity.STATUS_PROCESSING,
                    KbIndexOutboxEntity.STATUS_DONE, clock.instant());
            log.info("[kb-outbox] 索引待办完成 id={} op={} articleId={} version={}",
                    id, entity.getOperation(), entity.getArticleId(), entity.getVersionNo());
            return 1;
        } catch (Exception e) {
            fail(entity, e);
            return 1;
        }
    }

    /** 周期消费 PENDING 待办(定时任务调用) */
    public int drain(int batchSize) {
        List<KbIndexOutboxEntity> pending = outboxRepository
                .findTop50ByStatusOrderByIdAsc(KbIndexOutboxEntity.STATUS_PENDING);
        int limit = Math.min(Math.max(1, batchSize), pending.size());
        return dispatch(pending.subList(0, limit).stream().map(KbIndexOutboxEntity::getId).toList());
    }

    /**
     * 运维视图:按状态回查待办(最多 100 条)。
     *
     * <p>返回本层 DTO 而非实体,避免接入层直接依赖 repository/entity;
     * 同时把「哪些字段可对外」收敛在服务层。
     */
    public List<OutboxRow> listByStatus(String status) {
        return outboxRepository.findTop100ByStatusOrderByIdAsc(status).stream()
                .map(OutboxRow::from)
                .toList();
    }

    /** 各状态计数(运维入口展示积压/失败分布) */
    public Map<String, Long> statusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put(KbIndexOutboxEntity.STATUS_PENDING,
                outboxRepository.countByStatus(KbIndexOutboxEntity.STATUS_PENDING));
        counts.put(KbIndexOutboxEntity.STATUS_PROCESSING,
                outboxRepository.countByStatus(KbIndexOutboxEntity.STATUS_PROCESSING));
        counts.put(KbIndexOutboxEntity.STATUS_DONE,
                outboxRepository.countByStatus(KbIndexOutboxEntity.STATUS_DONE));
        counts.put(KbIndexOutboxEntity.STATUS_FAILED,
                outboxRepository.countByStatus(KbIndexOutboxEntity.STATUS_FAILED));
        return counts;
    }

    /** 按 ID 查运维视图(重放后回报最新状态) */
    public Optional<OutboxRow> findRow(Long id) {
        return outboxRepository.findById(id).map(OutboxRow::from);
    }

    /**
     * 手工重放一条 FAILED:重置为 PENDING 并立即消费一次。
     *
     * @return false 表示该行不存在或不是 FAILED(不可重放)
     */
    public boolean requeueFailed(Long id) {
        // 条件更新须在事务内执行;先提交重置,再交由 dispatch 的独立事务消费,
        // 否则 REQUIRES_NEW 的新事务看不到未提交的 PENDING。
        Integer changed = transactionTemplate.execute(
                status -> outboxRepository.requeueFailed(id, clock.instant()));
        if (changed == null || changed == 0) {
            return false;
        }
        dispatch(List.of(id));
        return true;
    }

    /** 回收滞留 PROCESSING 的行(进程崩溃/线程丢失) */
    public int recoverStale() {
        Duration staleAfter = properties.getOutbox().getStaleAfter();
        Instant now = clock.instant();
        // @Modifying 查询必须处于事务中;定时任务调用时没有外层事务
        Integer recovered = transactionTemplate.execute(
                status -> outboxRepository.resetStale(now.minus(staleAfter), now));
        return recovered == null ? 0 : recovered;
    }

    private void process(KbIndexOutboxEntity entity) {
        if (KbIndexOutboxEntity.OP_PUBLISH.equals(entity.getOperation())) {
            KbArticleEntity article = articleRepository.findById(entity.getArticleId()).orElse(null);
            if (article == null
                    || !KbArticleEntity.STATUS_PUBLISHED.equals(article.getStatus())
                    || article.getPublishedVersion() == null
                    || article.getPublishedVersion() != entity.getVersionNo()) {
                log.info("[kb-outbox] 发布待办已过期,跳过 articleId={} version={}",
                        entity.getArticleId(), entity.getVersionNo());
                return;
            }
            KbArticleVersionEntity version = versionRepository
                    .findByArticleIdAndVersion(entity.getArticleId(), entity.getVersionNo())
                    .orElseThrow(() -> new IllegalStateException("文章版本不存在"));
            indexer.index(article, version);
            return;
        }
        if (KbIndexOutboxEntity.OP_REMOVE.equals(entity.getOperation())) {
            KbArticleEntity article = articleRepository.findById(entity.getArticleId()).orElse(null);
            if (article != null
                    && KbArticleEntity.STATUS_PUBLISHED.equals(article.getStatus())
                    && article.getPublishedVersion() != null
                    && article.getPublishedVersion() == entity.getVersionNo()) {
                log.info("[kb-outbox] 删除待办对应当前发布版本,跳过 articleId={} version={}",
                        entity.getArticleId(), entity.getVersionNo());
                return;
            }
            indexer.remove(entity.getArticleId(), entity.getVersionNo());
            return;
        }
        throw new IllegalStateException("未知 outbox 操作: " + entity.getOperation());
    }

    private void fail(KbIndexOutboxEntity entity, Exception error) {
        int attempts = entity.getAttempts() + 1;
        boolean dead = attempts >= Math.max(1, properties.getOutbox().getMaxAttempts());
        String message = truncate(error.getMessage());
        outboxRepository.finish(entity.getId(),
                dead ? KbIndexOutboxEntity.STATUS_FAILED : KbIndexOutboxEntity.STATUS_PENDING,
                attempts, message, clock.instant());
        if (dead) {
            log.error("[kb-outbox] 索引待办失败已到上限 id={} op={} articleId={} version={} attempts={}: {}",
                    entity.getId(), entity.getOperation(), entity.getArticleId(),
                    entity.getVersionNo(), attempts, message);
        } else {
            log.warn("[kb-outbox] 索引待办失败,稍后重试 id={} op={} articleId={} version={} attempts={}: {}",
                    entity.getId(), entity.getOperation(), entity.getArticleId(),
                    entity.getVersionNo(), attempts, message);
        }
    }

    /** 运维可读的 outbox 行(不暴露 JPA 实体) */
    public record OutboxRow(Long id, String operation, String articleId, int version,
                            String status, int attempts, String lastError,
                            Instant createdAt, Instant updatedAt) {

        static OutboxRow from(KbIndexOutboxEntity entity) {
            return new OutboxRow(entity.getId(), entity.getOperation(), entity.getArticleId(),
                    entity.getVersionNo(), entity.getStatus(), entity.getAttempts(),
                    entity.getLastError(), entity.getCreatedAt(), entity.getUpdatedAt());
        }
    }

    private static String truncate(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }
}
