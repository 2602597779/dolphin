package com.dolphin.ticket.memory;

import com.dolphin.ticket.memory.repo.IncidentEpisodeEntity;
import com.dolphin.ticket.memory.repo.IncidentEpisodeRepository;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 情景记忆:结单沉淀、租户隔离召回、词面相似度排序。 */
class IncidentMemoryServiceTest {

    private final IncidentEpisodeRepository repository = mock(IncidentEpisodeRepository.class);
    private final TicketService ticketService = mock(TicketService.class);
    private final IncidentMemoryService service = new IncidentMemoryService(repository, ticketService);

    @Test
    void closedTicketIsCapturedWithTenantAndSymptom() {
        when(ticketService.get("T1")).thenReturn(Optional.of(new TicketService.Ticket(
                "T1", "实例 i-abc123 CPU 持续 100%,业务超时", "CLOSED", "cust-1")));
        ArgumentCaptor<IncidentEpisodeEntity> captor =
                ArgumentCaptor.forClass(IncidentEpisodeEntity.class);

        service.captureClosedTicket("T1", "扩容并重启实例");

        verify(repository).save(captor.capture());
        IncidentEpisodeEntity saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo("cust-1");
        assertThat(saved.getTicketId()).isEqualTo("T1");
        assertThat(saved.getCiRef()).isEqualTo("i-abc123");
        assertThat(saved.getSymptom()).contains("CPU");
        assertThat(saved.getResolution()).isEqualTo("扩容并重启实例");
        assertThat(saved.getOutcome()).isEqualTo("RESOLVED");
    }

    @Test
    void missingTicketIsSkipped() {
        when(ticketService.get("T2")).thenReturn(Optional.empty());

        service.captureClosedTicket("T2", "处置");

        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void recallRanksOverlappingEpisodeFirstWithinTenant() {
        when(repository.findTop50ByTenantIdOrderByCreatedAtDesc("cust-1")).thenReturn(List.of(
                episode("e1", "T1", "实例磁盘写满导致日志无法落盘", "清理磁盘并扩容"),
                episode("e2", "T2", "实例 OOM,进程被内核杀死", "调整堆内存并重启")));

        List<IncidentMemoryService.EpisodeView> hits = service.recall("实例 OOM 重启", "cust-1", 3);

        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).ticketId()).isEqualTo("T2");
        assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score());
    }

    @Test
    void tenantIsolationUsesTenantScopedQuery() {
        when(repository.findTop50ByTenantIdOrderByCreatedAtDesc("cust-1")).thenReturn(List.of());
        when(repository.findTop50ByOrderByCreatedAtDesc()).thenReturn(List.of(
                episode("e1", "T1", "OOM", "重启")));

        assertThat(service.recall("OOM", "cust-1", 3)).isEmpty();
        assertThat(service.recall("OOM", null, 3)).hasSize(1);
        verify(repository).findTop50ByTenantIdOrderByCreatedAtDesc(eq("cust-1"));
    }

    @Test
    void blankQueryOrNoOverlapReturnsEmpty() {
        when(repository.findTop50ByTenantIdOrderByCreatedAtDesc("cust-1")).thenReturn(List.of(
                episode("e1", "T1", "磁盘写满", "清理")));

        assertThat(service.recall(" ", "cust-1", 3)).isEmpty();
        assertThat(service.recall("网络抖动", "cust-1", 3)).isEmpty();
    }

    private static IncidentEpisodeEntity episode(String id, String ticketId,
                                                 String symptom, String resolution) {
        return new IncidentEpisodeEntity(id, "cust-1", ticketId, null, symptom, null,
                resolution, "RESOLVED", 0.5, Instant.parse("2026-12-01T00:00:00Z"));
    }
}
