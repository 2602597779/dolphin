package com.dolphin.ticket.knowledge;

import com.dolphin.identity.Permission;
import com.dolphin.identity.RequirePermission;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 索引 outbox 运维入口:查询终态失败行并手工重放。
 *
 * <p>outbox 的自动重试止于 {@code max-attempts},失败行会停在 FAILED 等待人工判断。
 * 这里提供最小可观测/可恢复能力:按状态回查、把 FAILED 重置为 PENDING 并立即消费一次。
 * 重放只重置失败计数,不绕过索引逻辑——文章版本已过期等“业务上就该跳过”的情况仍会被跳过。
 *
 * <p>本类只依赖 {@link KnowledgeIndexOutboxService},不直接触碰 repository/entity。
 */
@RestController
@RequestMapping("/api/admin/knowledge/outbox")
public class KnowledgeOutboxAdminController {

    private final KnowledgeIndexOutboxService outboxService;

    public KnowledgeOutboxAdminController(KnowledgeIndexOutboxService outboxService) {
        this.outboxService = outboxService;
    }

    /** 按状态回查(默认 FAILED),附各状态计数 */
    @GetMapping
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public Map<String, Object> list(@RequestParam(defaultValue = "FAILED") String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("counts", outboxService.statusCounts());
        body.put("items", outboxService.listByStatus(status));
        return body;
    }

    /** 手工重放一条 FAILED:重置为 PENDING 后立即消费一次 */
    @PostMapping("/{id}/retry")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<Map<String, Object>> retry(@PathVariable Long id) {
        if (!outboxService.requeueFailed(id)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "仅 FAILED 状态的待办可重放: " + id));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        outboxService.findRow(id).ifPresent(row -> {
            body.put("status", row.status());
            body.put("attempts", row.attempts());
            body.put("lastError", row.lastError());
        });
        return ResponseEntity.ok(body);
    }

    /** 手工消费一批 PENDING(演示/故障恢复用) */
    @PostMapping("/drain")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public Map<String, Object> drain(@RequestParam(defaultValue = "20") int batch) {
        int processed = outboxService.drain(batch);
        return Map.of("processed", processed, "counts", outboxService.statusCounts());
    }
}
