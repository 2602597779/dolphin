package com.dolphin.ticket.observability;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import com.dolphin.ticket.auth.AuthorizationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Agent 轨迹查询:工单维度按数据范围鉴权,运营维度需指标读权限。
 *
 * <p>只依赖 {@link AgentTraceRecorder},不直接触碰 repository/entity。
 */
@RestController
public class AgentTraceController {

    private final AgentTraceRecorder recorder;
    private final AuthorizationService authorizationService;

    public AgentTraceController(AgentTraceRecorder recorder, AuthorizationService authorizationService) {
        this.recorder = recorder;
        this.authorizationService = authorizationService;
    }

    /** 工单的 Agent 轨迹(租户/team 数据范围与工单一致) */
    @GetMapping("/api/tickets/{ticketId}/agent-trace")
    public Map<String, Object> byTicket(@PathVariable String ticketId, HttpServletRequest request) {
        authorizationService.requireTicketVisible(Principals.from(request), ticketId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ticketId", ticketId);
        body.put("runs", recorder.runsByTicket(ticketId));
        return body;
    }

    /** 运营全局查询最近 run(可选状态过滤) */
    @GetMapping("/api/admin/agent-runs")
    @RequirePermission(Permission.METRICS_READ)
    public Map<String, Object> recent(@RequestParam(required = false) String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status == null ? "ALL" : status);
        body.put("runs", recorder.recentRuns(status));
        return body;
    }

    /** 协作 run 的子 run(多 Agent 父子轨迹) */
    @GetMapping("/api/admin/agent-runs/{runId}/children")
    @RequirePermission(Permission.METRICS_READ)
    public Map<String, Object> children(@PathVariable String runId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("runId", runId);
        body.put("runs", recorder.childRuns(runId));
        return body;
    }

    /** 单次 run 详情 */
    @GetMapping("/api/admin/agent-runs/{runId}")
    @RequirePermission(Permission.METRICS_READ)
    public ResponseEntity<Map<String, Object>> byRun(@PathVariable String runId) {
        return recorder.findByRunId(runId)
                .<ResponseEntity<Map<String, Object>>>map(run -> ResponseEntity.ok(Map.of("run", run)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
