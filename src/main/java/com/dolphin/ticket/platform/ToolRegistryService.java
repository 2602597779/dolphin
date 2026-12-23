package com.dolphin.ticket.platform;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.platform.repo.ToolDefinitionEntity;
import com.dolphin.ticket.platform.repo.ToolDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 工具注册表:工具风险等级与启停。
 *
 * <p>规划白名单仍由代码静态定义,注册表只能「关」不能「开」:即使台账被改成启用,
 * 未在静态白名单里的工具依然不会被执行(双重防御)。
 */
@Service
public class ToolRegistryService {

    public record ToolView(String name, String riskLevel, String description, boolean enabled,
                           Instant updatedAt) {
    }

    private final ToolDefinitionRepository repository;
    private final AuditLogger auditLogger;

    public ToolRegistryService(ToolDefinitionRepository repository, AuditLogger auditLogger) {
        this.repository = repository;
        this.auditLogger = auditLogger;
    }

    public List<ToolView> list() {
        return repository.findAllByOrderByNameAsc().stream().map(ToolRegistryService::toView).toList();
    }

    /** 未登记按启用;台账关闭则工具不可用 */
    public boolean isEnabled(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return repository.findById(name).map(ToolDefinitionEntity::isEnabled).orElse(true);
    }

    @Transactional
    public ToolView update(String name, Boolean enabled, Principal principal) {
        ToolDefinitionEntity entity = repository.findById(name)
                .orElseThrow(() -> new IllegalArgumentException("工具未登记: " + name));
        if (enabled != null) {
            entity.setEnabled(enabled);
        }
        entity.setUpdatedAt(Instant.now());
        repository.save(entity);
        auditLogger.log("-", "tool-registry:update",
                "name=" + name + " enabled=" + entity.isEnabled(), principal);
        return toView(entity);
    }

    private static ToolView toView(ToolDefinitionEntity e) {
        return new ToolView(e.getName(), e.getRiskLevel(), e.getDescription(), e.isEnabled(),
                e.getUpdatedAt());
    }
}
