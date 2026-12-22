package com.dolphin.ticket.tool;

import com.dolphin.ticket.infra.audit.AuditLogger;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * 规划式诊断的拓扑/变更只读工具(最小实现)。
 *
 * <p>拓扑当前是确定性模拟数据;近期变更读真实 {@code change_request} 台账(按 CI 时间窗)。
 * 两者都不涉及写操作,也不返回审批链/回滚原因等敏感细节。
 */
@Component
public class TopologyTools {

    private final RecentChangeQuery recentChangeQuery;
    private final AuditLogger auditLogger;
    private final Clock clock;

    public TopologyTools(RecentChangeQuery recentChangeQuery, AuditLogger auditLogger, Clock clock) {
        this.recentChangeQuery = recentChangeQuery;
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    /** 查询服务/实例的最小依赖拓扑 */
    @Tool(name = "getServiceTopology", description = "查询服务或实例的上游/下游依赖与归属团队")
    public String getServiceTopology(@ToolParam(description = "服务 ID 或实例 ID") String serviceId) {
        auditLogger.log("-", "getServiceTopology", "serviceId=" + serviceId);
        if (serviceId == null || serviceId.isBlank()) {
            return "拓扑查询失败:serviceId 为空";
        }
        String id = serviceId.trim();
        return switch (id) {
            case "i-abc123" -> "service=" + id + " (ECS 实例); upstream=slb-main; "
                    + "downstream=rds-main; owner=team-ops; criticality=high";
            case "slb-main" -> "service=slb-main; upstream=gateway; downstream=" + id
                    + ",ecs-api-pool; owner=team-ops; criticality=high";
            case "rds-main" -> "service=rds-main; upstream=" + id + ",slb-main; "
                    + "downstream=none; owner=team-dba; criticality=high";
            default -> "service=" + id + "; upstream/downstream 未登记; owner=unknown; criticality=unknown";
        };
    }

    /** 查询 CI 近 N 小时变更记录(真实变更台账摘要) */
    @Tool(name = "getRecentChanges", description = "查询服务/实例近 N 小时的变更记录,用于关联故障与近期变更")
    public String getRecentChanges(@ToolParam(description = "服务 ID 或实例 ID") String serviceId,
                                   @ToolParam(description = "时间窗小时数,默认 24") int windowHours) {
        auditLogger.log("-", "getRecentChanges", "serviceId=" + serviceId + " windowHours=" + windowHours);
        if (serviceId == null || serviceId.isBlank()) {
            return "变更查询失败:serviceId 为空";
        }
        int hours = windowHours <= 0 ? 24 : Math.min(windowHours, 24 * 30);
        List<RecentChangeQuery.ChangeSummary> changes = recentChangeQuery.recentForCi(serviceId.trim(),
                clock.instant().minus(Duration.ofHours(hours)));
        if (changes.isEmpty()) {
            return "近 " + hours + " 小时无 " + serviceId.trim() + " 的变更记录";
        }
        StringBuilder sb = new StringBuilder("近 " + hours + " 小时变更记录:\n");
        for (RecentChangeQuery.ChangeSummary change : changes) {
            sb.append("- #").append(change.id()).append(' ').append(change.status())
                    .append(" risk=").append(change.riskLevel())
                    .append(" title=").append(change.title())
                    .append(" ticket=").append(change.ticketId() == null ? "-" : change.ticketId())
                    .append('\n');
        }
        return sb.toString();
    }
}
