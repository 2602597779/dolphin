package com.dolphin.ticket.infra.audit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 审计保留任务:每天清理超过保留期的审计行。
 *
 * <p>为什么需要:审计表只增不减会拖慢时间线查询并放大存储成本;
 * 合规上"保留 N 天 + 到期删除"比"永久保留但没人管"更可控。
 * 删除按 {@code at < cutoff} 单条 SQL 下推,不加载实体。
 */
@Component
public class AuditRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AuditRetentionJob.class);

    private final AuditLogRepository repository;
    private final AuditRetentionProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public AuditRetentionJob(AuditLogRepository repository, AuditRetentionProperties properties,
                             MeterRegistry meterRegistry, Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    /** 周期清理;方法可直接调用(单测用固定时钟驱动) */
    @Scheduled(cron = "${dolphin.audit.retention-cron:0 30 3 * * *}")
    @Transactional
    public void purge() {
        int days = properties.getRetentionDays();
        if (days <= 0) {
            log.debug("[audit] 保留天数={},跳过清理", days);
            return;
        }
        Instant cutoff = clock.instant().minus(Duration.ofDays(days));
        int deleted = repository.deleteByAtBefore(cutoff);
        if (deleted > 0) {
            Counter.builder("dolphin.audit.retention_deleted")
                    .description("审计保留期到期删除的行数")
                    .register(meterRegistry)
                    .increment(deleted);
            log.info("[audit] 保留策略清理完成: cutoff={} deleted={}", cutoff, deleted);
        }
    }
}
