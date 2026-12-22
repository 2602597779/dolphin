package com.dolphin.ticket.memory;

import com.dolphin.ticket.infra.audit.AuditLogger;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 只读情景记忆工具:按症状召回历史相似事故的处置方式。
 *
 * <p>租户由调用方作用域绑定({@link IncidentTenantContext}),模型不能通过参数越权;
 * 无作用域时按内部视角查询。
 */
@Component
public class IncidentMemoryTools {

    private final IncidentMemoryService memoryService;
    private final AuditLogger auditLogger;

    public IncidentMemoryTools(IncidentMemoryService memoryService, AuditLogger auditLogger) {
        this.memoryService = memoryService;
        this.auditLogger = auditLogger;
    }

    @Tool(name = "searchSimilarIncidents",
            description = "检索历史相似故障情景及其处置方式,用于参考过往根因与解决方案")
    public String searchSimilarIncidents(@ToolParam(description = "当前故障现象/关键词") String query) {
        auditLogger.log("-", "searchSimilarIncidents", "query=" + query);
        if (query == null || query.isBlank()) {
            return "情景记忆查询失败:query 为空";
        }
        List<IncidentMemoryService.EpisodeView> episodes = memoryService.recallSimilar(query, 3);
        if (episodes.isEmpty()) {
            return "无与「" + query.trim() + "」相似的历史故障情景";
        }
        StringBuilder sb = new StringBuilder("相似历史故障情景:\n");
        for (IncidentMemoryService.EpisodeView e : episodes) {
            sb.append("- [").append(e.ticketId()).append("] score=")
                    .append(String.format(java.util.Locale.ROOT, "%.2f", e.score()))
                    .append(" symptom=").append(e.symptom())
                    .append(" resolution=").append(e.resolution() == null ? "-" : e.resolution())
                    .append('\n');
        }
        return sb.toString();
    }
}
