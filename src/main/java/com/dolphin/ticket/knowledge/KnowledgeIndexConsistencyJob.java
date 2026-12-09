package com.dolphin.ticket.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 索引一致性定时巡检:默认每小时对账一次,发现漂移按配置自动修复。
 *
 * <p>开关与周期在 {@code dolphin.knowledge.consistency.*};关闭后仍可手动调用
 * {@code GET /api/knowledge/admin/index-consistency} 与 repair 接口。
 */
@Component
public class KnowledgeIndexConsistencyJob {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexConsistencyJob.class);

    private final KnowledgeIndexConsistencyService consistencyService;
    private final KnowledgeProperties properties;

    public KnowledgeIndexConsistencyJob(KnowledgeIndexConsistencyService consistencyService,
                                        KnowledgeProperties properties) {
        this.consistencyService = consistencyService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${dolphin.knowledge.consistency.scan-interval:1h}",
            initialDelayString = "${dolphin.knowledge.consistency.initial-delay:5m}")
    public void scan() {
        if (!properties.getConsistency().isEnabled()) {
            return;
        }
        try {
            KnowledgeIndexConsistencyService.Report report = properties.getConsistency().isAutoRepair()
                    ? consistencyService.repair() : consistencyService.check();
            if (!report.healthy()) {
                log.warn("[kb] 索引一致性巡检发现漂移: missing={} orphan={} unindexed={} "
                                + "modelMismatch={} staleLedger={} repairedArticles={} deletedOrphans={} issues={}",
                        report.missingVectors(), report.orphanVectors(), report.unindexedChunks(),
                        report.modelMismatchChunks(), report.staleLedgerChunks(),
                        report.repairedArticles(), report.deletedOrphans(), report.issues().size());
            }
        } catch (Exception e) {
            log.warn("[kb] 索引一致性巡检失败: {}", e.getMessage());
        }
    }
}
