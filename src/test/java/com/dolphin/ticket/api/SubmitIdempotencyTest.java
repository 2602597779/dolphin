package com.dolphin.ticket.api;

import com.dolphin.ticket.auth.ApiKeyAuthFilter;
import com.dolphin.ticket.auth.AuthorizationService;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.memory.TicketCheckpointStore;
import com.dolphin.ticket.service.ApprovalService;
import com.dolphin.ticket.service.ConversationService;
import com.dolphin.ticket.service.SubmitIdempotencyService;
import com.dolphin.ticket.service.TicketAsyncProperties;
import com.dolphin.ticket.service.TicketEventPublisher;
import com.dolphin.ticket.service.TicketGraphRunner;
import com.dolphin.ticket.service.TicketRoundService;
import com.dolphin.ticket.service.TicketService;
import com.dolphin.ticket.service.TicketStatusService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 提交入口幂等:同一凭证同一 requestId 只受理一次,重复提交回放首次工单。 */
class SubmitIdempotencyTest {

    private static final String CUSTOMER = "customer-1";

    private final TicketService ticketService = mock(TicketService.class);
    private final SubmitIdempotencyService idempotency = mock(SubmitIdempotencyService.class);
    private final ConversationService conversationService = mock(ConversationService.class);
    private final TicketGraphRunner graphRunner = mock(TicketGraphRunner.class);

    @Test
    void duplicateSubmitReplaysFirstTicketWithoutCreatingAgain() {
        when(idempotency.findTicket("customer:" + CUSTOMER, "req-1"))
                .thenReturn(Optional.of("T-FIRST"));

        var response = controller().submit(
                new TicketController.SubmitRequest("实例连不上", null, null, "req-1"), customerRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        assertThat(response.getBody()).containsEntry("ticketId", "T-FIRST")
                .containsEntry("duplicated", true);
        verify(ticketService, never()).create(anyString(), any(), anyString(), any(), any());
        verify(graphRunner, never()).enqueueSubmitRound(anyString(), anyString());
    }

    @Test
    void firstSubmitCreatesAndRecordsIdempotencyKey() {
        when(idempotency.findTicket(anyString(), anyString())).thenReturn(Optional.empty());
        when(ticketService.create(eq("实例连不上"), eq(CUSTOMER), eq("API"), any(), any()))
                .thenReturn("T-9");
        when(graphRunner.enqueueSubmitRound(eq("T-9"), anyString())).thenReturn(true);
        when(idempotency.recordOrGet("customer:" + CUSTOMER, "req-2", "T-9")).thenReturn("T-9");

        var response = controller().submit(
                new TicketController.SubmitRequest("实例连不上", null, null, "req-2"), customerRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        assertThat(response.getBody()).containsEntry("ticketId", "T-9")
                .containsEntry("duplicated", false);
        verify(idempotency).recordOrGet("customer:" + CUSTOMER, "req-2", "T-9");
    }

    @Test
    void concurrentWinnerTicketIsReplayed() {
        when(idempotency.findTicket(anyString(), anyString())).thenReturn(Optional.empty());
        when(ticketService.create(anyString(), any(), anyString(), any(), any()))
                .thenReturn("T-LOSER");
        when(graphRunner.enqueueSubmitRound(eq("T-LOSER"), anyString())).thenReturn(true);
        when(idempotency.recordOrGet("customer:" + CUSTOMER, "req-3", "T-LOSER"))
                .thenReturn("T-WINNER");

        var response = controller().submit(
                new TicketController.SubmitRequest("实例连不上", null, null, "req-3"), customerRequest());

        assertThat(response.getBody()).containsEntry("ticketId", "T-WINNER")
                .containsEntry("duplicated", true);
    }

    @Test
    void blankRequestIdSkipsIdempotency() {
        when(ticketService.create(anyString(), any(), anyString(), any(), any())).thenReturn("T-1");
        when(graphRunner.enqueueSubmitRound(eq("T-1"), anyString())).thenReturn(true);

        var response = controller().submit(
                new TicketController.SubmitRequest("实例连不上"), customerRequest());

        assertThat(response.getBody()).containsEntry("ticketId", "T-1")
                .containsEntry("duplicated", false);
        verify(idempotency, never()).findTicket(anyString(), anyString());
    }

    private MockHttpServletRequest customerRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(ApiKeyAuthFilter.CUSTOMER_ID_ATTR, CUSTOMER);
        return request;
    }

    private TicketController controller() {
        return new TicketController(ticketService, idempotency,
                mock(AuthorizationService.class), mock(ApprovalService.class), conversationService,
                mock(TicketCheckpointStore.class), mock(TicketRoundService.class),
                mock(AuditLogger.class), graphRunner, mock(TicketStatusService.class),
                mock(TicketEventPublisher.class), new TicketAsyncProperties());
    }
}
