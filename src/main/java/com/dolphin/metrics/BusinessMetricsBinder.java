package com.dolphin.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 业务指标注册:把 {@link MetricsService.Summary} 的运营口径暴露为 Prometheus Gauge。
 *
 * <p>为什么用缓存而不是 Gauge 内直接查库:Prometheus 每次抓取都会调用 Gauge 的取值函数,
 * 聚合查询会随抓取频率放大 DB 压力。这里由定时任务按固定间隔刷新快照,Gauge 只读内存。
 *
 * <p>指标命名与 README/面试话术一致:
 * {@code dolphin_business_automation_rate_pct} / {@code escalation_rate_pct} /
 * {@code approval_rate_pct} / {@code quality_pass_rate_pct} / {@code mttr_mean_seconds} /
 * {@code sla_compliance_rate_pct} / {@code csat_average} / {@code tickets_total}。
 */
@Component
public class BusinessMetricsBinder {

    private static final Logger log = LoggerFactory.getLogger(BusinessMetricsBinder.class);

    private final MetricsService metricsService;
    private final AtomicReference<MetricsService.Summary> snapshot = new AtomicReference<>();

    public BusinessMetricsBinder(MetricsService metricsService, MeterRegistry registry) {
        this.metricsService = metricsService;
        register(registry);
    }

    /** 定时刷新业务快照;查询失败保留上一次值并记日志,不让指标线程崩掉 */
    @Scheduled(fixedDelayString = "${dolphin.metrics.business-refresh-ms:60000}",
            initialDelayString = "${dolphin.metrics.business-initial-delay-ms:5000}")
    public void refresh() {
        try {
            snapshot.set(metricsService.summary());
        } catch (RuntimeException e) {
            log.warn("[metrics] 业务指标刷新失败,沿用上次快照: {}", e.toString());
        }
    }

    private void register(MeterRegistry registry) {
        gauge(registry, "dolphin.business.tickets_total",
                summary -> summary.totalTickets());
        gauge(registry, "dolphin.business.automation_rate_pct",
                summary -> summary.automationRatePct());
        gauge(registry, "dolphin.business.escalation_rate_pct",
                summary -> summary.escalationRatePct());
        gauge(registry, "dolphin.business.approval_rate_pct",
                summary -> summary.approvalRatePct());
        gauge(registry, "dolphin.business.quality_pass_rate_pct",
                summary -> summary.quality() == null ? 0.0 : summary.quality().passRatePct());
        gauge(registry, "dolphin.business.mttr_mean_seconds",
                summary -> summary.mttr() == null ? 0.0 : summary.mttr().meanSeconds());
        gauge(registry, "dolphin.business.sla_compliance_rate_pct",
                summary -> summary.sla() == null ? 0.0 : summary.sla().complianceRatePct());
        gauge(registry, "dolphin.business.csat_average",
                summary -> summary.csat() == null ? 0.0 : summary.csat().averageScore());
    }

    private void gauge(MeterRegistry registry, String name,
                       java.util.function.ToDoubleFunction<MetricsService.Summary> extractor) {
        Gauge.builder(name, snapshot, ref -> {
                    MetricsService.Summary value = ref.get();
                    return value == null ? 0.0 : extractor.applyAsDouble(value);
                })
                .description("Dolphin 业务指标(定时快照,口径见 README 运营指标)")
                .register(registry);
    }
}
