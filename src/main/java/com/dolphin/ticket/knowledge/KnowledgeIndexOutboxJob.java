package com.dolphin.ticket.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 索引 outbox 定时消费:回收滞留行 + 消费 PENDING(发布/归档后的兜底重试)。
 *
 * <p>开关与周期在 {@code dolphin.knowledge.outbox.*};正常路径已在事务提交后立即消费,
 * 本任务负责失败重试与进程崩溃后的回收。
 */
@Component
public class KnowledgeIndexOutboxJob {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexOutboxJob.class);

    private final KnowledgeIndexOutboxService outboxService;
    private final KnowledgeProperties properties;

    public KnowledgeIndexOutboxJob(KnowledgeIndexOutboxService outboxService,
                                   KnowledgeProperties properties) {
        this.outboxService = outboxService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${dolphin.knowledge.outbox.scan-interval:10s}",
            initialDelayString = "${dolphin.knowledge.outbox.initial-delay:5s}")
    public void drain() {
        if (!properties.getOutbox().isEnabled()) {
            return;
        }
        try {
            int recovered = outboxService.recoverStale();
            if (recovered > 0) {
                log.warn("[kb-outbox] 回收滞留 PROCESSING 行 count={}", recovered);
            }
            int processed = outboxService.drain(properties.getOutbox().getBatchSize());
            if (processed > 0) {
                log.info("[kb-outbox] 定时消费完成 processed={}", processed);
            }
        } catch (Exception e) {
            log.warn("[kb-outbox] 定时消费失败: {}", e.getMessage());
        }
    }
}
