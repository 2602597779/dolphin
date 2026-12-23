package com.dolphin.ticket.platform;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.platform.repo.AgentDefinitionEntity;
import com.dolphin.ticket.platform.repo.AgentDefinitionRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Agent 注册表:启停判断、未登记兜底、更新审计。 */
class AgentRegistryServiceTest {

    private final AgentDefinitionRepository repository = mock(AgentDefinitionRepository.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final AgentRegistryService service = new AgentRegistryService(repository, auditLogger);

    @Test
    void enabledFlagAndMissingDefinitionFallback() {
        AgentDefinitionEntity enabled = mock(AgentDefinitionEntity.class);
        when(enabled.isEnabled()).thenReturn(true);
        AgentDefinitionEntity disabled = mock(AgentDefinitionEntity.class);
        when(disabled.isEnabled()).thenReturn(false);
        when(repository.findById("planning-diagnosis")).thenReturn(Optional.of(disabled));
        when(repository.findById("diagnosis")).thenReturn(Optional.of(enabled));

        assertThat(service.isEnabled("planning-diagnosis")).isFalse();
        assertThat(service.isEnabled("diagnosis")).isTrue();
        // 台账缺行不阻断存量链路
        assertThat(service.isEnabled("not-registered")).isTrue();
        assertThat(service.isEnabled(" ")).isFalse();
    }

    @Test
    void updateWritesAuditAndRejectsUnknownAgent() {
        AgentDefinitionEntity entity = mock(AgentDefinitionEntity.class);
        when(entity.getName()).thenReturn("planning-diagnosis");
        when(entity.getVersion()).thenReturn("v2");
        when(entity.isEnabled()).thenReturn(false);
        when(repository.findById("planning-diagnosis")).thenReturn(Optional.of(entity));

        AgentRegistryService.AgentView view = service.update("planning-diagnosis", false, "v2",
                "team-ops", Principal.system());

        assertThat(view.enabled()).isFalse();
        verify(repository).save(entity);
        verify(auditLogger).log(org.mockito.ArgumentMatchers.eq("-"),
                org.mockito.ArgumentMatchers.eq("agent-registry:update"),
                org.mockito.ArgumentMatchers.contains("planning-diagnosis"),
                org.mockito.ArgumentMatchers.any());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.update("missing", true, null, null, Principal.system()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
