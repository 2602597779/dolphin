package com.dolphin.ticket.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 知识缺口留痕清理:按保留天数删除历史数据,避免无限增长。 */
@Component
public class KnowledgeGapRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapRetentionJob.class);

    private final KnowledgeGapService gapService;

    public KnowledgeGapRetentionJob(KnowledgeGapService gapService) {
        this.gapService = gapService;
    }

    @Scheduled(cron = "${dolphin.knowledge.gap.retention-cron:0 40 3 * * *}")
    public void cleanup() {
        try {
            int deleted = gapService.cleanup();
            if (deleted > 0) {
                log.info("[kb] 知识缺口留痕清理完成 deleted={}", deleted);
            }
        } catch (Exception e) {
            log.warn("[kb] 知识缺口留痕清理失败: {}", e.getMessage());
        }
    }
}
