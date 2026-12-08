package com.dolphin.sla;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.service.TicketService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * SLA 策略与暂停计时接口。
 *
 * <ul>
 *   <li>策略维护:按「租户 + 优先级」覆盖全局时限,scopeKey='*' 为全局默认;</li>
 *   <li>暂停/恢复:人工等待客户补充信息或第三方处理期间冻结计时,恢复后累计暂停时长,巡检不计入超时。</li>
 * </ul>
 *
 * <p>所有写操作落审计,actor 取 {@link Principal};请求体不接受操作人字段。
 */
@RestController
@RequestMapping("/api/sla")
public class SlaPolicyController {

    private final SlaPolicyService policyService;
    private final TicketService ticketService;
    private final AuditLogger auditLogger;

    public SlaPolicyController(SlaPolicyService policyService, TicketService ticketService,
                               AuditLogger auditLogger) {
        this.policyService = policyService;
        this.ticketService = ticketService;
        this.auditLogger = auditLogger;
    }

    /** 策略列表(含停用行);查看指标权限即可读 */
    @GetMapping("/policies")
    @RequirePermission(Permission.METRICS_READ)
    public List<SlaPolicyService.PolicyView> policies() {
        return policyService.list();
    }

    /** 新增/更新策略:scopeKey 空 = 全局默认;时限单位分钟,必须为正 */
    @PutMapping("/policies/{priority}")
    @RequirePermission(Permission.SLA_MANAGE)
    public ResponseEntity<?> upsert(@PathVariable String priority,
                                    @RequestBody PolicyRequest body,
                                    HttpServletRequest request) {
        try {
            SlaPolicyService.PolicyView view = policyService.upsert(
                    body.scopeKey(), priority, body.responseMinutes(), body.resolveMinutes(),
                    body.enabled() == null || body.enabled());
            Principal actor = Principals.from(request);
            auditLogger.log("sla-policy", "sla-policy-upsert",
                    view.scopeKey() + "/" + view.priority() + " response=" + view.responseMinutes()
                            + "m resolve=" + view.resolveMinutes() + "m enabled=" + view.enabled(), actor);
            return ResponseEntity.ok(view);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 暂停 SLA 计时;重复暂停返回 409 */
    @PostMapping("/tickets/{ticketId}/pause")
    @RequirePermission(Permission.TICKET_ASSIGN)
    public ResponseEntity<?> pause(@PathVariable String ticketId, HttpServletRequest request) {
        if (ticketService.get(ticketId).isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "工单不存在"));
        }
        if (!ticketService.pauseSla(ticketId)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "工单已处于暂停状态"));
        }
        auditLogger.log(ticketId, "sla-pause", "SLA 计时暂停", Principals.from(request));
        return ResponseEntity.ok(Map.of("ticketId", ticketId, "paused", true));
    }

    /** 恢复 SLA 计时;未暂停返回 409 */
    @PostMapping("/tickets/{ticketId}/resume")
    @RequirePermission(Permission.TICKET_ASSIGN)
    public ResponseEntity<?> resume(@PathVariable String ticketId, HttpServletRequest request) {
        if (ticketService.get(ticketId).isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "工单不存在"));
        }
        if (!ticketService.resumeSla(ticketId)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "工单未处于暂停状态"));
        }
        auditLogger.log(ticketId, "sla-resume", "SLA 计时恢复", Principals.from(request));
        return ResponseEntity.ok(Map.of("ticketId", ticketId, "paused", false));
    }

    /** 策略写入请求;enabled 缺省 true */
    public record PolicyRequest(String scopeKey, int responseMinutes, int resolveMinutes, Boolean enabled) {
    }
}
