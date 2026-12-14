package com.dolphin.ticket.api;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import com.dolphin.ticket.auth.AuthorizationService;
import com.dolphin.ticket.service.HumanTicketPool;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 人工工单池 REST 接口:专员查询待办、认领、完结。
 *
 * <p>来源:图编排 escalateHuman 节点落队的转人工任务(执行验证失败/建议不可信/高危超范围等)。
 * 完结时工单状态自动转 CLOSED。
 *
 * <p>RBAC:列表需 HUMAN_LIST,认领需 HUMAN_CLAIM,完结需 HUMAN_RESOLVE_OWN(仅本人认领或 ADMIN)。
 * 认领人/完结人一律取自安全主体,请求体字段不再采信。
 */
@RestController
@RequestMapping("/api/human-tickets")
public class HumanTicketController {

    /** 认领请求体(owner 字段仅为兼容旧客户端,已忽略;认领人取自安全主体) */
    public record ClaimRequest(String owner) {
    }

    /** 完结请求体(note 可选,处理结论留痕) */
    public record ResolveRequest(String note) {
    }

    private final HumanTicketPool pool;
    private final AuthorizationService authorizationService;

    public HumanTicketController(HumanTicketPool pool, AuthorizationService authorizationService) {
        this.pool = pool;
        this.authorizationService = authorizationService;
    }

    /** 查询人工任务(status 可选:WAITING/CLAIMED/RESOLVED,缺省全量;按 team 数据范围过滤) */
    @RequirePermission(Permission.HUMAN_LIST)
    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    HttpServletRequest httpRequest) {
        List<HumanTicketPool.HumanTask> tasks =
                pool.list(status, Principals.from(httpRequest));
        return Map.of("total", tasks.size(), "tasks", tasks);
    }

    /** 认领:WAITING → CLAIMED,认领人取自安全主体 */
    @RequirePermission(Permission.HUMAN_CLAIM)
    @PostMapping("/{ticketId}/claim")
    public ResponseEntity<Map<String, Object>> claim(@PathVariable String ticketId,
                                                     @RequestBody(required = false) ClaimRequest request,
                                                     HttpServletRequest httpRequest) {
        Principal principal = Principals.from(httpRequest);
        authorizationService.requireTicketVisible(principal, ticketId);
        Optional<HumanTicketPool.HumanTask> task = pool.get(ticketId);
        if (task.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "人工任务不存在: " + ticketId));
        }
        return pool.claim(ticketId, principal)
                .<ResponseEntity<Map<String, Object>>>map(t -> ResponseEntity.ok(Map.of(
                        "ticketId", t.ticketId(), "status", t.status(), "owner", t.owner())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "任务当前状态不允许认领: " + task.get().status())));
    }

    /** 完结:CLAIMED → RESOLVED,工单转 CLOSED;仅认领人本人或 ADMIN */
    @RequirePermission(Permission.HUMAN_RESOLVE_OWN)
    @PostMapping("/{ticketId}/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@PathVariable String ticketId,
                                                       @RequestBody(required = false) ResolveRequest request,
                                                       HttpServletRequest httpRequest) {
        Principal principal = Principals.from(httpRequest);
        authorizationService.requireTicketVisible(principal, ticketId);
        Optional<HumanTicketPool.HumanTask> task = pool.get(ticketId);
        if (task.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "人工任务不存在: " + ticketId));
        }
        authorizationService.requireTaskOwnerOrAdmin(principal, task.get());
        String note = request == null ? null : request.note();
        return pool.resolve(ticketId, principal, note)
                .<ResponseEntity<Map<String, Object>>>map(t -> ResponseEntity.ok(Map.of(
                        "ticketId", t.ticketId(), "status", t.status(), "owner", t.owner())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "任务当前状态不允许完结(需先认领): " + task.get().status())));
    }
}
