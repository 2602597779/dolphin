package com.dolphin.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 业务指标绑定:快照刷新后 Gauge 暴露与口径一致,未刷新时安全返回 0。 */
class BusinessMetricsBinderTest {

    @Test
    void gaugesReflectLatestBusinessSnapshot() {
        MetricsService metrics = mock(MetricsService.class);
        when(metrics.summary()).thenReturn(new MetricsService.Summary(
                "2026-12-14T00:00:00Z", 100, Map.of(), Map.of(),
                80, 60, 75.0,
                12, 12.0,
                20, 20.0,
                new MetricsService.Quality(40, 36, 3, 1, 90.0),
                new MetricsService.Mttr(50, 1200.0, 900.0),
                new MetricsService.Sla(5, 95.0),
                new MetricsService.Csat(30, 4.5, 37.5)));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetricsBinder binder = new BusinessMetricsBinder(metrics, registry);

        binder.refresh();

        assertThat(registry.get("dolphin.business.tickets_total").gauge().value()).isEqualTo(100.0);
        assertThat(registry.get("dolphin.business.automation_rate_pct").gauge().value()).isEqualTo(75.0);
        assertThat(registry.get("dolphin.business.escalation_rate_pct").gauge().value()).isEqualTo(12.0);
        assertThat(registry.get("dolphin.business.approval_rate_pct").gauge().value()).isEqualTo(20.0);
        assertThat(registry.get("dolphin.business.quality_pass_rate_pct").gauge().value()).isEqualTo(90.0);
        assertThat(registry.get("dolphin.business.mttr_mean_seconds").gauge().value()).isEqualTo(1200.0);
        assertThat(registry.get("dolphin.business.sla_compliance_rate_pct").gauge().value()).isEqualTo(95.0);
        assertThat(registry.get("dolphin.business.csat_average").gauge().value()).isEqualTo(4.5);
    }

    @Test
    void gaugesAreZeroBeforeFirstRefresh() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new BusinessMetricsBinder(mock(MetricsService.class), registry);

        assertThat(registry.get("dolphin.business.tickets_total").gauge().value()).isZero();
    }

    @Test
    void refreshFailureKeepsLastSnapshot() {
        MetricsService metrics = mock(MetricsService.class);
        when(metrics.summary())
                .thenReturn(summaryWithTickets(10))
                .thenThrow(new IllegalStateException("db down"));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetricsBinder binder = new BusinessMetricsBinder(metrics, registry);

        binder.refresh();
        binder.refresh();

        assertThat(registry.get("dolphin.business.tickets_total").gauge().value()).isEqualTo(10.0);
    }

    private MetricsService.Summary summaryWithTickets(long total) {
        return new MetricsService.Summary("now", total, Map.of(), Map.of(),
                0, 0, 0, 0, 0, 0, 0,
                new MetricsService.Quality(0, 0, 0, 0, 0),
                new MetricsService.Mttr(0, 0, 0),
                new MetricsService.Sla(0, 100),
                new MetricsService.Csat(0, 0, 0));
    }
}
