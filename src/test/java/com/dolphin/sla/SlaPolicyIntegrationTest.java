package com.dolphin.sla;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SLA 策略/暂停/报表下钻端到端回归(MockMvc 走完整认证 + 授权链路)。
 *
 * <p>覆盖:策略写权限(VIEWER 403 / ADMIN 200)、非法优先级 400、暂停幂等(重复 409)、
 * 客户无指派权限 403、CSV 导出与非法 groupBy 400。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-sla;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-sla-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class SlaPolicyIntegrationTest {

    private static final String ADMIN = OperatorSeeder.DEMO_KEY_ADMIN;
    private static final String VIEWER = OperatorSeeder.DEMO_KEY_VIEWER;
    private static final String AGENT = OperatorSeeder.DEMO_KEY_AGENT;
    private static final String CUSTOMER = CustomerSeeder.DEMO_KEY_ALPHA;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;
    @Autowired
    private TicketService ticketService;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
    }

    @Test
    void viewerCanReadPoliciesButCannotWriteThem() throws Exception {
        mockMvc.perform(get("/api/sla/policies").header("X-Operator-Key", VIEWER))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/sla/policies/P1")
                        .header("X-Operator-Key", VIEWER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseMinutes\":10,\"resolveMinutes\":60}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminUpsertsPolicyAndItBecomesVisible() throws Exception {
        mockMvc.perform(put("/api/sla/policies/P2")
                        .header("X-Operator-Key", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeKey\":\"cust-001\",\"responseMinutes\":15,\"resolveMinutes\":90}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeKey").value("cust-001"))
                .andExpect(jsonPath("$.responseMinutes").value(15));

        mockMvc.perform(get("/api/sla/policies").header("X-Operator-Key", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.scopeKey=='cust-001' && @.priority=='P2')]").exists());
    }

    @Test
    void invalidPriorityIsBadRequest() throws Exception {
        mockMvc.perform(put("/api/sla/policies/P9")
                        .header("X-Operator-Key", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseMinutes\":10,\"resolveMinutes\":60}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void pauseIsIdempotentAndCustomerCannotPause() throws Exception {
        String ticketId = ticketService.create("暂停接口验证", "cust-001");

        mockMvc.perform(post("/api/sla/tickets/" + ticketId + "/pause")
                        .header("X-API-Key", CUSTOMER))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/sla/tickets/" + ticketId + "/pause")
                        .header("X-Operator-Key", AGENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(true));

        mockMvc.perform(post("/api/sla/tickets/" + ticketId + "/pause")
                        .header("X-Operator-Key", AGENT))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/sla/tickets/" + ticketId + "/resume")
                        .header("X-Operator-Key", AGENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(false));
    }

    @Test
    void csvExportReturnsAttachmentAndRejectsUnknownGroupBy() throws Exception {
        ticketService.create("CSV 导出验证", "cust-001");

        String csv = mockMvc.perform(get("/api/metrics/tickets.csv")
                        .param("groupBy", "status")
                        .header("X-Operator-Key", VIEWER))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andReturn().getResponse().getContentAsString();
        assertThat(csv).startsWith("groupBy,key,created,closed,breached");

        mockMvc.perform(get("/api/metrics/tickets")
                        .param("groupBy", "region")
                        .header("X-Operator-Key", VIEWER))
                .andExpect(status().isBadRequest());
    }
}
