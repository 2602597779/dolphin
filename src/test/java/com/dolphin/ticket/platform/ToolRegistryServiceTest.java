package com.dolphin.ticket.platform;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.platform.repo.ToolDefinitionEntity;
import com.dolphin.ticket.platform.repo.ToolDefinitionRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 工具注册表:启停判断与未登记兜底。 */
class ToolRegistryServiceTest {

    private final ToolDefinitionRepository repository = mock(ToolDefinitionRepository.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final ToolRegistryService service = new ToolRegistryService(repository, auditLogger);

    @Test
    void disabledToolIsNotAvailable() {
        ToolDefinitionEntity disabled = mock(ToolDefinitionEntity.class);
        when(disabled.isEnabled()).thenReturn(false);
        when(repository.findById("getLogs")).thenReturn(Optional.of(disabled));

        assertThat(service.isEnabled("getLogs")).isFalse();
        assertThat(service.isEnabled("unknown-tool")).isTrue();
        assertThat(service.isEnabled(null)).isFalse();
    }

    @Test
    void updatePersistsAndAudits() {
        ToolDefinitionEntity entity = mock(ToolDefinitionEntity.class);
        when(entity.getName()).thenReturn("getMetrics");
        when(entity.getRiskLevel()).thenReturn("READ");
        when(entity.isEnabled()).thenReturn(false);
        when(repository.findById("getMetrics")).thenReturn(Optional.of(entity));

        ToolRegistryService.ToolView view = service.update("getMetrics", false, Principal.system());

        assertThat(view.enabled()).isFalse();
        verify(repository).save(entity);
        verify(auditLogger).log(org.mockito.ArgumentMatchers.eq("-"),
                org.mockito.ArgumentMatchers.eq("tool-registry:update"),
                org.mockito.ArgumentMatchers.contains("getMetrics"),
                org.mockito.ArgumentMatchers.any());
    }
}
