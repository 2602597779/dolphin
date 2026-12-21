package com.dolphin.ticket.observability;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.OperatorSeeder;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Agent 轨迹端到端:诊断图执行后落 run/step,工单维度按租户隔离,运营可按权限查询。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-agent-trace;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-agent-trace-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class AgentTraceIntegrationTest {

    private static final String FAULT_MESSAGE = "ECS 服务器 i-abc123 连不上了,请帮我重启实例恢复";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;
    @Autowired
    private AgentTraceRecorder recorder;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
    }

    @Test
    void diagnosisRunIsQueryableByTicketAndAdmin() throws Exception {
        String ticketId = submit();
        awaitStatus(ticketId, TicketService.STATUS_PENDING_APPROVAL);

        // 工单维度:运营按 team 数据范围可见
        mockMvc.perform(get("/api/tickets/{id}/agent-trace", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketId").value(ticketId))
                .andExpect(jsonPath("$.runs[0].agentName").value("diagnosis"))
                .andExpect(jsonPath("$.runs[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.runs[0].steps[0].phase").value("PLAN"))
                .andExpect(jsonPath("$.runs[0].steps[1].phase").value("SYNTHESIZE"));

        // 跨租户客户不可见
        mockMvc.perform(get("/api/tickets/{id}/agent-trace", ticketId)
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_BETA))
                .andExpect(status().isNotFound());

        // 运营全局查询需要 METRICS_READ
        mockMvc.perform(get("/api/admin/agent-runs")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runs[0].agentName").value("diagnosis"));

        AgentTraceRecorder.RunView run = recorder.runsByTicket(ticketId).get(0);
        assertThat(run.steps()).anySatisfy(step -> assertThat(step.phase()).isEqualTo("PLAN"));
    }

    private String submit() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_ALPHA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + FAULT_MESSAGE + "\"}"))
                .andExpect(status().isAccepted())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        return body.replaceAll(".*\"ticketId\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    private void awaitStatus(String ticketId, String expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            String status = ticketService.get(ticketId).map(TicketService.Ticket::status).orElse(null);
            if (expected.equals(status)) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("等待工单状态超时 ticketId=" + ticketId + " expected=" + expected);
    }
}
