package com.dolphin.incident;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 事故查询与处置:运营读走 INCIDENT_READ,确认/解决走 INCIDENT_MANAGE。 */
@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    public record ResolveRequest(String summary) {
    }

    private final IncidentService service;

    public IncidentController(IncidentService service) {
        this.service = service;
    }

    @GetMapping
    @RequirePermission(Permission.INCIDENT_READ)
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) String tenantId,
                                    @RequestParam(defaultValue = "50") int limit) {
        return Map.of("incidents", service.recent(status, tenantId, limit));
    }

    @GetMapping("/{id}")
    @RequirePermission(Permission.INCIDENT_READ)
    public ResponseEntity<Map<String, Object>> get(@PathVariable String id) {
        try {
            return ResponseEntity.ok(Map.of("incident", service.get(id)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/{id}/acknowledge")
    @RequirePermission(Permission.INCIDENT_MANAGE)
    public ResponseEntity<Map<String, Object>> acknowledge(@PathVariable String id,
                                                           HttpServletRequest request) {
        try {
            return ResponseEntity.ok(Map.of("incident",
                    service.acknowledge(id, Principals.from(request))));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{id}/resolve")
    @RequirePermission(Permission.INCIDENT_MANAGE)
    public ResponseEntity<Map<String, Object>> resolve(@PathVariable String id,
                                                       @RequestBody(required = false) ResolveRequest body,
                                                       HttpServletRequest request) {
        String summary = body == null ? null : body.summary();
        try {
            return ResponseEntity.ok(Map.of("incident",
                    service.resolve(id, summary, Principals.from(request))));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
