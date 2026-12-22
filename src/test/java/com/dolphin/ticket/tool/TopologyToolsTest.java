package com.dolphin.ticket.tool;

import com.dolphin.ticket.infra.audit.AuditLogger;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 拓扑/近期变更只读工具:模拟拓扑、真实变更摘要、空窗口。 */
class TopologyToolsTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    private final RecentChangeQuery recentChangeQuery = mock(RecentChangeQuery.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final TopologyTools tools = new TopologyTools(recentChangeQuery, auditLogger,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void knownInstanceReturnsTopology() {
        assertThat(tools.getServiceTopology("i-abc123"))
                .contains("upstream=slb-main")
                .contains("owner=team-ops");
        assertThat(tools.getServiceTopology("unknown-svc")).contains("未登记");
        assertThat(tools.getServiceTopology(" ")).contains("serviceId 为空");
    }

    @Test
    void recentChangesAreSummarizedFromChangeLedger() {
        when(recentChangeQuery.recentForCi(eq("i-abc123"), any())).thenReturn(List.of(
                new RecentChangeQuery.ChangeSummary(7L, "T1", "重启实例", "SUCCEEDED", "MEDIUM", NOW, NOW)));

        String result = tools.getRecentChanges("i-abc123", 12);

        assertThat(result).contains("近 12 小时变更记录")
                .contains("#7 SUCCEEDED")
                .contains("ticket=T1");
    }

    @Test
    void emptyWindowReturnsExplicitNone() {
        when(recentChangeQuery.recentForCi(eq("i-abc123"), any())).thenReturn(List.of());

        assertThat(tools.getRecentChanges("i-abc123", 24)).contains("无 i-abc123 的变更记录");
        assertThat(tools.getRecentChanges("i-abc123", 0)).contains("近 24 小时");
    }
}
