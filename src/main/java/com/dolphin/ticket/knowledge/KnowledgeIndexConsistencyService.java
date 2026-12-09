package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleVersionRepository;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import com.dolphin.ticket.rag.VectorStoreInventory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 索引一致性巡检:以 {@code kb_chunk} 台账为权威,对账向量库实际 ID。
 *
 * <p>能发现的漂移:
 * <ul>
 *   <li>已发布版本的 chunk 不在向量库(发布中途失败/快照损坏)→ 重索引</li>
 *   <li>向量库存在台账中没有的 ID(改版/归档删除失败)→ 删除孤儿向量</li>
 *   <li>已发布 chunk 的 {@code indexedAt} 为空(向量已写但台账未标记)→ 重索引</li>
 *   <li>embedding 模型与台账不一致(换模型后旧向量不可用)→ 重索引</li>
 *   <li>非当前发布版本仍留有已索引台账(改版切换残留)→ 删除对应版本</li>
 * </ul>
 *
 * <p>修复是幂等的:重索引按 chunkId 覆盖写,孤儿删除按 ID 精确删。
 * 结构性问题(发布版本缺失/无 chunk)只报告,不猜测修复。
 */
@Service
public class KnowledgeIndexConsistencyService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexConsistencyService.class);
    private static final int MAX_ISSUES = 200;

    private final KbArticleRepository articleRepository;
    private final KbArticleVersionRepository versionRepository;
    private final KbChunkRepository chunkRepository;
    private final KnowledgeIndexer indexer;
    private final ObjectProvider<VectorStoreInventory> inventoryProvider;
    private final String embeddingModel;

    private final AtomicInteger missingGauge = new AtomicInteger();
    private final AtomicInteger orphanGauge = new AtomicInteger();
    private final AtomicInteger unindexedGauge = new AtomicInteger();
    private final AtomicInteger modelMismatchGauge = new AtomicInteger();
    private final AtomicInteger staleLedgerGauge = new AtomicInteger();
    private final Counter reindexedArticles;
    private final Counter deletedOrphanVectors;

    public KnowledgeIndexConsistencyService(KbArticleRepository articleRepository,
                                            KbArticleVersionRepository versionRepository,
                                            KbChunkRepository chunkRepository,
                                            KnowledgeIndexer indexer,
                                            ObjectProvider<VectorStoreInventory> inventoryProvider,
                                            MeterRegistry meterRegistry,
                                            @Value("${spring.ai.openai.embedding.options.model:unknown}")
                                            String embeddingModel) {
        this.articleRepository = articleRepository;
        this.versionRepository = versionRepository;
        this.chunkRepository = chunkRepository;
        this.indexer = indexer;
        this.inventoryProvider = inventoryProvider;
        this.embeddingModel = embeddingModel;
        meterRegistry.gauge("dolphin.knowledge.index.missing", missingGauge);
        meterRegistry.gauge("dolphin.knowledge.index.orphan", orphanGauge);
        meterRegistry.gauge("dolphin.knowledge.index.unindexed", unindexedGauge);
        meterRegistry.gauge("dolphin.knowledge.index.model_mismatch", modelMismatchGauge);
        meterRegistry.gauge("dolphin.knowledge.index.stale_ledger", staleLedgerGauge);
        this.reindexedArticles = meterRegistry.counter("dolphin.knowledge.index.repairs", "type", "reindex");
        this.deletedOrphanVectors = meterRegistry.counter("dolphin.knowledge.index.repairs", "type", "orphan");
    }

    public record Issue(String type, String articleId, String detail) {
    }

    public record Report(boolean inventoryAvailable, int publishedArticles, int expectedChunks,
                         int indexedLedgerChunks, int vectorCount, int missingVectors,
                         int orphanVectors, int unindexedChunks, int modelMismatchChunks,
                         int staleLedgerChunks, int repairedArticles, int deletedOrphans,
                         int removedStaleVersions, boolean healthy, List<Issue> issues) {
    }

    /** 只读巡检:只报告,不修改任何状态 */
    public Report check() {
        return analyze(false);
    }

    /** 巡检并修复:重索引缺失/未标记/模型不一致的文章,删除孤儿向量与残留版本 */
    public Report repair() {
        return analyze(true);
    }

    private Report analyze(boolean repair) {
        List<Issue> issues = new ArrayList<>();
        List<KbArticleEntity> published = articleRepository
                .findByStatusOrderByUpdatedAtDesc(KbArticleEntity.STATUS_PUBLISHED);

        Set<String> expected = new LinkedHashSet<>();
        Map<String, String> expectedOwner = new HashMap<>();
        Map<String, KbArticleEntity> articleById = new HashMap<>();
        Map<String, KbArticleVersionEntity> versionByArticle = new HashMap<>();
        Set<String> reindexArticles = new LinkedHashSet<>();

        int expectedChunks = 0;
        int unindexed = 0;
        int modelMismatch = 0;
        for (KbArticleEntity article : published) {
            articleById.put(article.getId(), article);
            Integer publishedVersion = article.getPublishedVersion();
            if (publishedVersion == null) {
                addIssue(issues, "MISSING_PUBLISHED_VERSION", article.getId(),
                        "已发布文章缺少 publishedVersion");
                continue;
            }
            KbArticleVersionEntity version = versionRepository
                    .findByArticleIdAndVersion(article.getId(), publishedVersion).orElse(null);
            if (version == null) {
                addIssue(issues, "MISSING_VERSION", article.getId(),
                        "publishedVersion=" + publishedVersion + " 的版本记录不存在");
                continue;
            }
            List<KbChunkEntity> chunks = chunkRepository
                    .findByArticleIdAndVersionOrderByChunkIndexAsc(article.getId(), publishedVersion);
            if (chunks.isEmpty()) {
                addIssue(issues, "EMPTY_CHUNKS", article.getId(),
                        "publishedVersion=" + publishedVersion + " 没有 chunk 台账");
                continue;
            }
            versionByArticle.put(article.getId(), version);
            expectedChunks += chunks.size();
            boolean needReindex = false;
            for (KbChunkEntity chunk : chunks) {
                expected.add(chunk.getChunkId());
                expectedOwner.put(chunk.getChunkId(), article.getId());
                if (chunk.getIndexedAt() == null) {
                    unindexed++;
                    needReindex = true;
                } else if (!embeddingModel.equals(chunk.getEmbeddingModel())) {
                    modelMismatch++;
                    needReindex = true;
                }
            }
            if (needReindex) {
                reindexArticles.add(article.getId());
            }
        }

        // 非当前发布版本却已索引的台账(改版/归档删除失败残留)
        int staleLedger = 0;
        Map<String, Set<Integer>> staleVersions = new LinkedHashMap<>();
        List<KbChunkEntity> indexedLedger = chunkRepository.findByIndexedAtIsNotNull();
        for (KbChunkEntity chunk : indexedLedger) {
            KbArticleEntity article = articleById.get(chunk.getArticleId());
            boolean current = article != null && article.getPublishedVersion() != null
                    && article.getPublishedVersion() == chunk.getVersion();
            if (!current) {
                staleLedger++;
                staleVersions.computeIfAbsent(chunk.getArticleId(), key -> new HashSet<>())
                        .add(chunk.getVersion());
                addIssue(issues, "STALE_LEDGER", chunk.getArticleId(),
                        "version=" + chunk.getVersion() + " 已索引但不是当前发布版本");
            }
        }

        VectorStoreInventory inventory = inventoryProvider.getIfAvailable();
        boolean inventoryAvailable = inventory != null;
        Set<String> actual = inventoryAvailable ? inventory.indexedIds() : Set.of();
        Set<String> missing = new LinkedHashSet<>(expected);
        missing.removeAll(actual);
        Set<String> orphan = new LinkedHashSet<>(actual);
        orphan.removeAll(expected);
        if (!inventoryAvailable) {
            addIssue(issues, "INVENTORY_UNAVAILABLE", null,
                    "当前向量库未实现 VectorStoreInventory,无法枚举实际 ID");
        } else {
            for (String chunkId : missing) {
                String owner = expectedOwner.get(chunkId);
                if (owner != null) {
                    reindexArticles.add(owner);
                }
                addIssue(issues, "MISSING_VECTOR", owner, "chunkId=" + chunkId);
            }
            for (String chunkId : orphan) {
                addIssue(issues, "ORPHAN_VECTOR", null, "chunkId=" + chunkId);
            }
        }

        int repairedArticles = 0;
        int deletedOrphans = 0;
        int removedStaleVersions = 0;
        if (repair) {
            for (String articleId : reindexArticles) {
                KbArticleEntity article = articleById.get(articleId);
                KbArticleVersionEntity version = versionByArticle.get(articleId);
                if (article == null || version == null) {
                    continue;
                }
                try {
                    indexer.index(article, version);
                    repairedArticles++;
                } catch (Exception e) {
                    addIssue(issues, "REINDEX_FAILED", articleId, e.getMessage());
                }
            }
            for (Map.Entry<String, Set<Integer>> entry : staleVersions.entrySet()) {
                for (Integer version : entry.getValue()) {
                    try {
                        indexer.remove(entry.getKey(), version);
                        removedStaleVersions++;
                    } catch (Exception e) {
                        addIssue(issues, "STALE_REMOVE_FAILED", entry.getKey(),
                                "version=" + version + " " + e.getMessage());
                    }
                }
            }
            if (!orphan.isEmpty()) {
                try {
                    indexer.deleteVectors(orphan);
                    deletedOrphans = orphan.size();
                } catch (Exception e) {
                    addIssue(issues, "ORPHAN_DELETE_FAILED", null, e.getMessage());
                }
            }
            if (repairedArticles > 0) {
                reindexedArticles.increment(repairedArticles);
            }
            if (deletedOrphans > 0) {
                deletedOrphanVectors.increment(deletedOrphans);
            }
            if (repairedArticles > 0 || deletedOrphans > 0 || removedStaleVersions > 0) {
                log.info("[kb] 索引一致性修复: reindexedArticles={} deletedOrphans={} removedStaleVersions={}",
                        repairedArticles, deletedOrphans, removedStaleVersions);
            }
        }

        missingGauge.set(missing.size());
        orphanGauge.set(orphan.size());
        unindexedGauge.set(unindexed);
        modelMismatchGauge.set(modelMismatch);
        staleLedgerGauge.set(staleLedger);

        boolean healthy = inventoryAvailable
                && missing.isEmpty() && orphan.isEmpty()
                && unindexed == 0 && modelMismatch == 0 && staleLedger == 0
                && issues.stream().noneMatch(issue -> isStructural(issue.type()));
        return new Report(inventoryAvailable, published.size(), expectedChunks, indexedLedger.size(),
                actual.size(), missing.size(), orphan.size(), unindexed, modelMismatch, staleLedger,
                repairedArticles, deletedOrphans, removedStaleVersions, healthy, List.copyOf(issues));
    }

    private static boolean isStructural(String type) {
        return "MISSING_PUBLISHED_VERSION".equals(type) || "MISSING_VERSION".equals(type)
                || "EMPTY_CHUNKS".equals(type) || "INVENTORY_UNAVAILABLE".equals(type);
    }

    private static void addIssue(List<Issue> issues, String type, String articleId, String detail) {
        if (issues.size() < MAX_ISSUES) {
            issues.add(new Issue(type, articleId, detail));
        }
    }
}
