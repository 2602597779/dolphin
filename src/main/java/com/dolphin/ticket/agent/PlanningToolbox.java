package com.dolphin.ticket.agent;

import com.dolphin.ticket.memory.IncidentMemoryTools;
import com.dolphin.ticket.tool.DiagnosisTools;
import com.dolphin.ticket.tool.ResourceTools;
import com.dolphin.ticket.tool.TopologyTools;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * 规划循环的只读工具面:动作名 → 确定性 Java 调用。
 *
 * <p>白名单即事实来源:计划里出现未注册工具直接判非法,绝不猜测执行。
 */
@Component
public class PlanningToolbox {

    public static final String GET_INSTANCE_STATUS = "getInstanceStatus";
    public static final String GET_METRICS = "getMetrics";
    public static final String SEARCH_SIMILAR_TICKETS = "searchSimilarTickets";
    public static final String GET_LOGS = "getLogs";
    public static final String GET_ACTIVE_ALERTS = "getActiveAlerts";
    public static final String GET_SERVICE_TOPOLOGY = "getServiceTopology";
    public static final String GET_RECENT_CHANGES = "getRecentChanges";
    public static final String SEARCH_SIMILAR_INCIDENTS = "searchSimilarIncidents";

    private static final Set<String> ALLOWED = Set.of(
            GET_INSTANCE_STATUS, GET_METRICS, SEARCH_SIMILAR_TICKETS, GET_LOGS,
            GET_ACTIVE_ALERTS, GET_SERVICE_TOPOLOGY, GET_RECENT_CHANGES,
            SEARCH_SIMILAR_INCIDENTS);

    private final ResourceTools resourceTools;
    private final DiagnosisTools diagnosisTools;
    private final TopologyTools topologyTools;
    private final IncidentMemoryTools incidentMemoryTools;
    private final com.dolphin.ticket.platform.ToolRegistryService toolRegistry;

    public PlanningToolbox(ResourceTools resourceTools, DiagnosisTools diagnosisTools,
                           TopologyTools topologyTools, IncidentMemoryTools incidentMemoryTools,
                           com.dolphin.ticket.platform.ToolRegistryService toolRegistry) {
        this.resourceTools = resourceTools;
        this.diagnosisTools = diagnosisTools;
        this.topologyTools = topologyTools;
        this.incidentMemoryTools = incidentMemoryTools;
        this.toolRegistry = toolRegistry;
    }

    public Set<String> allowedTools() {
        return ALLOWED;
    }

    /** 静态白名单 + 注册表启停(注册表只能收紧,不能放开静态白名单) */
    public boolean supports(String tool) {
        return tool != null && ALLOWED.contains(tool) && toolRegistry.isEnabled(tool);
    }

    /** 执行一次只读工具;参数缺失/工具未注册抛 IllegalArgumentException */
    public String execute(String tool, Map<String, String> args) {
        Map<String, String> safe = args == null ? Map.of() : args;
        return switch (tool) {
            case GET_INSTANCE_STATUS -> resourceTools.getInstanceStatus(required(safe, "instanceId"));
            case GET_METRICS -> resourceTools.getMetrics(required(safe, "instanceId"),
                    safe.getOrDefault("metricName", "cpu"));
            case GET_LOGS -> resourceTools.getLogs(required(safe, "instanceId"),
                    safe.getOrDefault("keyword", ""));
            case GET_ACTIVE_ALERTS -> resourceTools.getActiveAlerts(required(safe, "instanceId"));
            case SEARCH_SIMILAR_TICKETS -> diagnosisTools.searchSimilarTickets(
                    required(safe, "query"), intArg(safe, "topK", 3));
            case GET_SERVICE_TOPOLOGY -> topologyTools.getServiceTopology(
                    required(safe, "serviceId"));
            case GET_RECENT_CHANGES -> topologyTools.getRecentChanges(
                    required(safe, "serviceId"), intArg(safe, "windowHours", 24));
            case SEARCH_SIMILAR_INCIDENTS -> incidentMemoryTools.searchSimilarIncidents(
                    required(safe, "query"));
            default -> throw new IllegalArgumentException("未注册的规划工具: " + tool);
        };
    }

    private static String required(Map<String, String> args, String key) {
        String value = args.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("工具参数缺失: " + key);
        }
        return value;
    }

    private static int intArg(Map<String, String> args, String key, int defaultValue) {
        try {
            return Integer.parseInt(args.getOrDefault(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
