package com.dolphin.ticket.platform;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.platform.repo.AgentDefinitionEntity;
import com.dolphin.ticket.platform.repo.AgentDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Agent 注册表:Agent 定义、版本与启停。
 *
 * <p>运行期只做「是否启用」判断;缺失定义按启用处理,保证存量部署不因台账缺行而瘫痪。
 */
@Service
public class AgentRegistryService {

    public record AgentView(String name, String version, String stage, String description,
                            boolean enabled, String owner, Instant updatedAt) {
    }

    private final AgentDefinitionRepository repository;
    private final AuditLogger auditLogger;

    public AgentRegistryService(AgentDefinitionRepository repository, AuditLogger auditLogger) {
        this.repository = repository;
        this.auditLogger = auditLogger;
    }

    public List<AgentView> list() {
        return repository.findAllByOrderByNameAsc().stream().map(AgentRegistryService::toView).toList();
    }

    /** 未登记按启用,避免台账缺行导致主链路失效 */
    public boolean isEnabled(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return repository.findById(name).map(AgentDefinitionEntity::isEnabled).orElse(true);
    }

    @Transactional
    public AgentView update(String name, Boolean enabled, String version, String owner,
                            Principal principal) {
        AgentDefinitionEntity entity = repository.findById(name)
                .orElseThrow(() -> new IllegalArgumentException("Agent 未登记: " + name));
        if (enabled != null) {
            entity.setEnabled(enabled);
        }
        if (version != null && !version.isBlank()) {
            entity.setVersion(version.trim());
        }
        if (owner != null && !owner.isBlank()) {
            entity.setOwner(owner.trim());
        }
        entity.setUpdatedAt(Instant.now());
        repository.save(entity);
        auditLogger.log("-", "agent-registry:update",
                "name=" + name + " enabled=" + entity.isEnabled() + " version=" + entity.getVersion(),
                principal);
        return toView(entity);
    }

    private static AgentView toView(AgentDefinitionEntity e) {
        return new AgentView(e.getName(), e.getVersion(), e.getStage(), e.getDescription(),
                e.isEnabled(), e.getOwner(), e.getUpdatedAt());
    }
}
