package com.dolphin.incident;

import com.dolphin.identity.Principal;
import com.dolphin.incident.repo.IncidentEntity;
import com.dolphin.incident.repo.IncidentRepository;
import com.dolphin.ticket.infra.audit.AuditLogger;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 事故聚合与状态机:CI 聚合、严重度升级、确认/解决收敛。 */
class IncidentServiceTest {

    private final IncidentRepository repository = mock(IncidentRepository.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final IncidentService service = new IncidentService(repository, auditLogger,
            new SimpleMeterRegistry());

    @Test
    void firstAlertOpensIncidentAndSubsequentAlertsMerge() {
        when(repository.findFirstByDedupeKeyAndStatusNotOrderByStartedAtDesc("ci:i-1", "RESOLVED"))
                .thenReturn(Optional.empty());
        ArgumentCaptor<IncidentEntity> captor = ArgumentCaptor.forClass(IncidentEntity.class);

        IncidentService.IngestResult opened = service.ingest("fp-1", "CpuHigh", "warning",
                "CPU 高", "i-1", Instant.parse("2026-12-23T00:00:00Z"));

        assertThat(opened.created()).isTrue();
        assertThat(opened.incident().severity()).isEqualTo("P2");
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getDedupeKey()).isEqualTo("ci:i-1");
        assertThat(captor.getValue().getStatus()).isEqualTo("OPEN");
    }

    @Test
    void mergeEscalatesSeverityAndCountsAlerts() {
        IncidentEntity active = new IncidentEntity("INC-1", null, "ci:i-1", "CpuHigh @ i-1",
                "P2", "OPEN", "ALERT", "i-1", 1, Instant.now());
        when(repository.findFirstByDedupeKeyAndStatusNotOrderByStartedAtDesc("ci:i-1", "RESOLVED"))
                .thenReturn(Optional.of(active));

        IncidentService.IngestResult result = service.ingest("fp-2", "CpuHigh", "critical",
                "CPU 100%", "i-1", null);

        assertThat(result.created()).isFalse();
        assertThat(result.incident().severity()).isEqualTo("P1");
        assertThat(result.incident().alertCount()).isEqualTo(2);
    }

    @Test
    void acknowledgeThenResolveFollowsStateMachine() {
        IncidentEntity entity = new IncidentEntity("INC-2", "cust-1", "alert:Down", "Down",
                "P1", "OPEN", "ALERT", null, 1, Instant.now());
        when(repository.findById("INC-2")).thenReturn(Optional.of(entity));

        assertThat(service.acknowledge("INC-2", Principal.system()).status())
                .isEqualTo(IncidentService.STATUS_ACKNOWLEDGED);
        assertThat(service.resolve("INC-2", "已恢复", Principal.system()).status())
                .isEqualTo(IncidentService.STATUS_RESOLVED);

        assertThatThrownBy(() -> service.resolve("INC-2", "again", Principal.system()))
                .isInstanceOf(IllegalStateException.class);
        verify(auditLogger).log(org.mockito.ArgumentMatchers.eq("INC-2"),
                org.mockito.ArgumentMatchers.eq("incident:resolve"),
                org.mockito.ArgumentMatchers.contains("已恢复"),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void missingCiFallsBackToAlertRuleKeyAndUnknownIncidentRejected() {
        assertThat(IncidentService.dedupeKey("Down", null)).isEqualTo("alert:Down");
        assertThat(IncidentService.dedupeKey(null, " i-9 ")).isEqualTo("ci:i-9");
        when(repository.findById(anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("missing"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, org.mockito.Mockito.never()).save(any());
    }
}
