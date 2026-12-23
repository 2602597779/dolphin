package com.dolphin.ticket.agent;

import com.dolphin.ticket.memory.IncidentMemoryTools;
import com.dolphin.ticket.platform.ToolRegistryService;
import com.dolphin.ticket.tool.DiagnosisTools;
import com.dolphin.ticket.tool.ResourceTools;
import com.dolphin.ticket.tool.TopologyTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 规划白名单工具面:参数路由、默认值、缺参/未注册工具拒绝。 */
class PlanningToolboxTest {

    private final ResourceTools resourceTools = mock(ResourceTools.class);
    private final DiagnosisTools diagnosisTools = mock(DiagnosisTools.class);
    private final TopologyTools topologyTools = mock(TopologyTools.class);
    private final IncidentMemoryTools incidentMemoryTools = mock(IncidentMemoryTools.class);
    private final ToolRegistryService toolRegistry = mock(ToolRegistryService.class);
    private final PlanningToolbox toolbox = new PlanningToolbox(resourceTools, diagnosisTools,
            topologyTools, incidentMemoryTools, toolRegistry);

    @BeforeEach
    void setUp() {
        when(toolRegistry.isEnabled(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
    }

    @Test
    void dispatchesResourceAndDiagnosisTools() {
        when(resourceTools.getInstanceStatus("i-1")).thenReturn("RUNNING");
        when(resourceTools.getMetrics("i-1", "cpu")).thenReturn("cpu=90%");
        when(resourceTools.getLogs("i-1", "oom")).thenReturn("oom-killer");
        when(resourceTools.getActiveAlerts("i-1")).thenReturn("[P1] down");
        when(diagnosisTools.searchSimilarTickets("重启", 3)).thenReturn("历史");

        assertThat(toolbox.execute("getInstanceStatus", Map.of("instanceId", "i-1"))).isEqualTo("RUNNING");
        assertThat(toolbox.execute("getMetrics", Map.of("instanceId", "i-1", "metricName", "cpu")))
                .isEqualTo("cpu=90%");
        assertThat(toolbox.execute("getLogs", Map.of("instanceId", "i-1", "keyword", "oom")))
                .isEqualTo("oom-killer");
        assertThat(toolbox.execute("getActiveAlerts", Map.of("instanceId", "i-1"))).isEqualTo("[P1] down");
        assertThat(toolbox.execute("searchSimilarTickets", Map.of("query", "重启"))).isEqualTo("历史");
    }

    @Test
    void dispatchesTopologyAndChangesWithDefaults() {
        when(topologyTools.getServiceTopology("i-1")).thenReturn("topology");
        when(topologyTools.getRecentChanges("i-1", 24)).thenReturn("changes");

        assertThat(toolbox.execute("getServiceTopology", Map.of("serviceId", "i-1"))).isEqualTo("topology");
        assertThat(toolbox.execute("getRecentChanges", Map.of("serviceId", "i-1"))).isEqualTo("changes");
        verify(topologyTools).getRecentChanges("i-1", 24);
    }

    @Test
    void dispatchesIncidentMemoryTool() {
        when(incidentMemoryTools.searchSimilarIncidents("OOM")).thenReturn("历史情景");

        assertThat(toolbox.execute("searchSimilarIncidents", Map.of("query", "OOM")))
                .isEqualTo("历史情景");
        assertThat(toolbox.supports("searchSimilarIncidents")).isTrue();
    }

    @Test
    void registryCanDisableWhitelistedTool() {
        when(toolRegistry.isEnabled("getLogs")).thenReturn(false);

        assertThat(toolbox.supports("getLogs")).isFalse();
        assertThat(toolbox.supports("getMetrics")).isTrue();
    }

    @Test
    void unknownToolAndMissingArgsAreRejected() {
        assertThat(toolbox.supports("restartInstance")).isFalse();
        assertThatThrownBy(() -> toolbox.execute("restartInstance", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未注册");
        assertThatThrownBy(() -> toolbox.execute("getInstanceStatus", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("instanceId");
    }
}
