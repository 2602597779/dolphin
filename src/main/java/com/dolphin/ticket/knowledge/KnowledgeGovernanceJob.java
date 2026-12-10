package com.dolphin.ticket.knowledge;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 知识治理定时巡检:待审超时/复审到期提醒。
 *
 * <p>周期与阈值见 {@code dolphin.knowledge.governance.*};关闭后仍可手动调用
 * {@code GET /api/knowledge/admin/review-due} 查看到期项。
 */
@Component
public class KnowledgeGovernanceJob {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGovernanceJob.class);

    private final KnowledgeGovernanceService governanceService;
    private final KnowledgeProperties properties;
    private final Counter pendingReminders;
    private final Counter contentReminders;

    public KnowledgeGovernanceJob(KnowledgeGovernanceService governanceService,
                                  KnowledgeProperties properties, MeterRegistry meterRegistry) {
        this.governanceService = governanceService;
        this.properties = properties;
        this.pendingReminders = Counter.builder("dolphin.knowledge.governance.reminders")
                .tag("kind", KnowledgeGovernanceService.KIND_PENDING_OVERDUE)
                .register(meterRegistry);
        this.contentReminders = Counter.builder("dolphin.knowledge.governance.reminders")
                .tag("kind", KnowledgeGovernanceService.KIND_CONTENT_DUE)
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${dolphin.knowledge.governance.scan-interval:1h}",
            initialDelayString = "${dolphin.knowledge.governance.initial-delay:5m}")
    public void scan() {
        if (!properties.getGovernance().isEnabled()) {
            return;
        }
        try {
            var reminded = governanceService.remindDue();
            for (var item : reminded) {
                if (KnowledgeGovernanceService.KIND_PENDING_OVERDUE.equals(item.kind())) {
                    pendingReminders.increment();
                } else {
                    contentReminders.increment();
                }
            }
            if (!reminded.isEmpty()) {
                log.info("[kb] 治理巡检提醒 {} 篇(待审超时/复审到期)", reminded.size());
            }
        } catch (Exception e) {
            log.warn("[kb] 治理巡检失败: {}", e.getMessage());
        }
    }
}
