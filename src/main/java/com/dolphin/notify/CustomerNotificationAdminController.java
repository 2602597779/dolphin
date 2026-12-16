package com.dolphin.notify;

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
 * 客户通知 outbox 运维入口:按状态/工单回查,手工重放 DEAD 行,手工消费一批。
 *
 * <p>只依赖服务层,不直接触碰 repository/entity。
 */
@RestController
@RequestMapping("/api/admin/customer-notifications")
public class CustomerNotificationAdminController {

    private final CustomerNotificationService notificationService;

    public CustomerNotificationAdminController(CustomerNotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** 按状态回查(默认 DEAD),附各状态计数 */
    @GetMapping
    @RequirePermission(Permission.NOTIFICATION_MANAGE)
    public Map<String, Object> list(@RequestParam(defaultValue = "DEAD") String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("counts", notificationService.statusCounts());
        body.put("items", notificationService.listByStatus(status));
        return body;
    }

    /** 按工单回查通知轨迹 */
    @GetMapping("/tickets/{ticketId}")
    @RequirePermission(Permission.NOTIFICATION_MANAGE)
    public Map<String, Object> byTicket(@PathVariable String ticketId) {
        return Map.of("ticketId", ticketId, "items", notificationService.listByTicket(ticketId));
    }

    /** 手工重放一条 DEAD 通知 */
    @PostMapping("/{id}/retry")
    @RequirePermission(Permission.NOTIFICATION_MANAGE)
    public ResponseEntity<Map<String, Object>> retry(@PathVariable Long id) {
        if (!notificationService.requeueDead(id)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "仅 DEAD 状态的通知可重放: " + id));
        }
        return ResponseEntity.ok(Map.of("id", id, "status", "PENDING"));
    }

    /** 手工消费一批到期 PENDING */
    @PostMapping("/drain")
    @RequirePermission(Permission.NOTIFICATION_MANAGE)
    public Map<String, Object> drain(@RequestParam(defaultValue = "20") int batch) {
        int processed = notificationService.drain(batch);
        return Map.of("processed", processed, "counts", notificationService.statusCounts());
    }
}
