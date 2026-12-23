package com.dolphin.ticket.platform;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Agent 平台控制面:Agent/工具注册表查询与启停。
 *
 * <p>读走指标读权限;写走平台管理权限(仅 ADMIN),变更留审计。
 */
@RestController
@RequestMapping("/api/admin/platform")
public class PlatformRegistryController {

    public record AgentUpdate(Boolean enabled, String version, String owner) {
    }

    public record ToolUpdate(Boolean enabled) {
    }

    private final AgentRegistryService agentRegistry;
    private final ToolRegistryService toolRegistry;

    public PlatformRegistryController(AgentRegistryService agentRegistry,
                                      ToolRegistryService toolRegistry) {
        this.agentRegistry = agentRegistry;
        this.toolRegistry = toolRegistry;
    }

    @GetMapping("/agents")
    @RequirePermission(Permission.METRICS_READ)
    public Map<String, Object> agents() {
        return Map.of("agents", agentRegistry.list());
    }

    @PutMapping("/agents/{name}")
    @RequirePermission(Permission.PLATFORM_MANAGE)
    public ResponseEntity<Map<String, Object>> updateAgent(@PathVariable String name,
                                                           @RequestBody AgentUpdate update,
                                                           HttpServletRequest request) {
        try {
            return ResponseEntity.ok(Map.of("agent", agentRegistry.update(name, update.enabled(),
                    update.version(), update.owner(), Principals.from(request))));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/tools")
    @RequirePermission(Permission.METRICS_READ)
    public Map<String, Object> tools() {
        return Map.of("tools", toolRegistry.list());
    }

    @PutMapping("/tools/{name}")
    @RequirePermission(Permission.PLATFORM_MANAGE)
    public ResponseEntity<Map<String, Object>> updateTool(@PathVariable String name,
                                                          @RequestBody ToolUpdate update,
                                                          HttpServletRequest request) {
        try {
            return ResponseEntity.ok(Map.of("tool", toolRegistry.update(name, update.enabled(),
                    Principals.from(request))));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
