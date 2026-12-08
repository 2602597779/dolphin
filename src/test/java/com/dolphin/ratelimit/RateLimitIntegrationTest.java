package com.dolphin.ratelimit;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.OperatorSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 限流端到端回归:验证过滤器顺序(认证后按凭证计数)与 429 语义。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-ratelimit;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-ratelimit-vector-store.json",
        "dolphin.rate-limit.capacity=2",
        "dolphin.rate-limit.tenant-daily-quota=1"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class RateLimitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void thirdRequestFromSameOperatorIsRejected() throws Exception {
        String key = OperatorSeeder.DEMO_KEY_VIEWER;
        mockMvc.perform(get("/api/metrics/summary").header("X-Operator-Key", key))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/metrics/summary").header("X-Operator-Key", key))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/metrics/summary").header("X-Operator-Key", key))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void tenantDailyQuotaRejectsSecondSubmit() throws Exception {
        String key = CustomerSeeder.DEMO_KEY_ALPHA;
        String body = "{\"message\":\"配额验证工单\"}";
        mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted());
        mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value(
                        org.hamcrest.Matchers.containsString("配额已用尽")));
    }
}
