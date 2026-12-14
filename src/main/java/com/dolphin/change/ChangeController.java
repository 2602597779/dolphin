package com.dolphin.change;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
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

import java.time.Instant;
import java.util.Map;

/**
 * 变更单入口:创建 → 提交 → 会签 → 执行 → 验证 → 回滚/取消。
 *
 * <p>权限分三档:CHANGE_READ 查看、CHANGE_MANAGE 推进生命周期(AGENT/ADMIN)、
 * CHANGE_APPROVE 审批(APPROVER/ADMIN)。资源级可见性由 {@link ChangeService} 校验:
 * 关联工单的变更沿用工单的租户/team 数据范围,独立变更仅运营可见。
 */
@RestController
@RequestMapping("/api/changes")
public class ChangeController {

    private final ChangeService changeService;

    public ChangeController(ChangeService changeService) {
        this.changeService = changeService;
    }

    /** 创建变更(ticketId 可空=独立计划变更) */
    public record CreateRequest(String ticketId, String title, String description, String changeType,
                                String riskLevel, String ciRef, String plan, String rollbackPlan,
                                Integer requiredApprovals, Instant scheduledAt) {
    }

    /** 审批决策(approved=false 即驳回) */
    public record ApproveRequest(boolean approved, String reason) {
    }

    /** 执行结果(success=false 落 FAILED,便于后续回滚) */
    public record ExecuteRequest(boolean success, String result) {
    }

    /** 验证结论 */
    public record VerifyRequest(String note) {
    }

    /** 回滚/取消原因 */
    public record ReasonRequest(String reason) {
    }

    @PostMapping
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> create(@RequestBody CreateRequest request, HttpServletRequest http) {
        try {
            ChangeService.ChangeView view = changeService.create(new ChangeService.CreateCommand(
                    request.ticketId(), request.title(), request.description(), request.changeType(),
                    request.riskLevel(), request.ciRef(), request.plan(), request.rollbackPlan(),
                    request.requiredApprovals(), request.scheduledAt()), principal(http));
            return ResponseEntity.status(HttpStatus.CREATED).body(view);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping
    @RequirePermission(Permission.CHANGE_READ)
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) String ticketId,
                                    HttpServletRequest http) {
        return Map.of("items", changeService.list(status, ticketId, principal(http)));
    }

    @GetMapping("/{id}")
    @RequirePermission(Permission.CHANGE_READ)
    public ChangeService.ChangeView get(@PathVariable Long id, HttpServletRequest http) {
        return changeService.get(id, principal(http));
    }

    @PostMapping("/{id}/submit")
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> submit(@PathVariable Long id, HttpServletRequest http) {
        return respond(changeService.submit(id, principal(http)));
    }

    @PostMapping("/{id}/approve")
    @RequirePermission(Permission.CHANGE_APPROVE)
    public ResponseEntity<?> approve(@PathVariable Long id, @RequestBody ApproveRequest request,
                                     HttpServletRequest http) {
        return respond(changeService.approve(id, request.approved(), request.reason(),
                principal(http)));
    }

    @PostMapping("/{id}/execute")
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> execute(@PathVariable Long id, @RequestBody ExecuteRequest request,
                                     HttpServletRequest http) {
        return respond(changeService.execute(id, request.success(), request.result(),
                principal(http)));
    }

    @PostMapping("/{id}/verify")
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> verify(@PathVariable Long id, @RequestBody VerifyRequest request,
                                    HttpServletRequest http) {
        return respond(changeService.verify(id, request.note(), principal(http)));
    }

    @PostMapping("/{id}/rollback")
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> rollback(@PathVariable Long id, @RequestBody ReasonRequest request,
                                      HttpServletRequest http) {
        return respond(changeService.rollback(id, request.reason(), principal(http)));
    }

    @PostMapping("/{id}/cancel")
    @RequirePermission(Permission.CHANGE_MANAGE)
    public ResponseEntity<?> cancel(@PathVariable Long id, @RequestBody ReasonRequest request,
                                    HttpServletRequest http) {
        return respond(changeService.cancel(id, request.reason(), principal(http)));
    }

    private ResponseEntity<?> respond(ChangeService.OperationResult result) {
        if (result.ok()) {
            return ResponseEntity.ok(Map.of("ok", true, "message", result.message()));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("ok", false, "error", result.message()));
    }

    private Principal principal(HttpServletRequest request) {
        return Principals.from(request);
    }
}
