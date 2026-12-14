package com.dolphin.identity;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import com.dolphin.ticket.service.TicketService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 登录/JWT 端到端回归:密码换令牌、Bearer 鉴权、篡改拒绝、静态 key 兼容、
 * 历史 SHA-256 透明升级、吊销账号拒绝、JWT team 声明参与数据范围。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-auth-login;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-auth-login-vector-store.json",
        "dolphin.auth.jwt.secret=0123456789abcdef0123456789abcdef"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class AuthLoginIntegrationTest {

    private static final String PAY_TEAM = "team-pay";
    private static final String PAY_AGENT_KEY = "op-demo-pay-agent";
    private static final String LEGACY_KEY = "op-demo-legacy";
    private static final String DISABLED_KEY = "op-demo-disabled";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;
    @Autowired
    private AppUserRepository appUserRepository;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
        if (appUserRepository.findById("u-pay-agent").isEmpty()) {
            appUserRepository.save(new AppUserEntity("u-pay-agent", "pay-agent", "支付组坐席",
                    AppUserService.hash(PAY_AGENT_KEY), PasswordHasher.hash(PAY_AGENT_KEY),
                    Role.AGENT, PAY_TEAM, true, Instant.now()));
        }
        if (appUserRepository.findById("u-legacy").isEmpty()) {
            // 历史数据:只有 SHA-256 api_key_hash,没有 password_hash
            appUserRepository.save(new AppUserEntity("u-legacy", "legacy", "历史账号",
                    AppUserService.hash(LEGACY_KEY), Role.AGENT, "team-ops", true, Instant.now()));
        }
        // 测试间共享上下文:把可能被上个用例吊销的演示账号恢复,保证用例独立
        appUserRepository.findById("u-agent").ifPresent(agent -> {
            if (!agent.isEnabled()) {
                agent.setEnabled(true);
                appUserRepository.save(agent);
            }
        });
        if (appUserRepository.findById("u-disabled").isEmpty()) {
            appUserRepository.save(new AppUserEntity("u-disabled", "disabled", "已吊销账号",
                    AppUserService.hash(DISABLED_KEY), PasswordHasher.hash(DISABLED_KEY),
                    Role.AGENT, "team-ops", false, Instant.now()));
        }
    }

    @Test
    void loginReturnsJwtAndProfile() throws Exception {
        mockMvc.perform(login("admin", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.user.username").value("admin"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.user.teamId").value("team-ops"));
    }

    @Test
    void refreshRotatesTokensAndRejectsReplay() throws Exception {
        String originalRefresh = refreshOf("admin", OperatorSeeder.DEMO_KEY_ADMIN);

        MvcResult refreshed = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.RefreshRequest(originalRefresh))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andReturn();
        JsonNode body = objectMapper.readTree(refreshed.getResponse().getContentAsByteArray());
        String newAccess = body.path("token").asText();
        String newRefresh = body.path("refreshToken").asText();
        assertThat(newRefresh).isNotEqualTo(originalRefresh);

        mockMvc.perform(get("/api/metrics/summary")
                        .header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk());

        // 旧 refresh 已轮换作废:重放必须 401
        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.RefreshRequest(originalRefresh))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesRefreshToken() throws Exception {
        String refresh = refreshOf("admin", OperatorSeeder.DEMO_KEY_ADMIN);

        mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.RefreshRequest(refresh))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.RefreshRequest(refresh))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void disablingAccountBlocksRefresh() throws Exception {
        String refresh = refreshOf("agent", OperatorSeeder.DEMO_KEY_AGENT);
        AppUserEntity agent = appUserRepository.findById("u-agent").orElseThrow();
        agent.setEnabled(false);
        appUserRepository.save(agent);

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.RefreshRequest(refresh))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rememberMeIsAcceptedAndReturnsSession() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AuthController.LoginRequest("admin",
                                        OperatorSeeder.DEMO_KEY_ADMIN, true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());
    }

    @Test
    void wrongPasswordOrDisabledAccountReturns401() throws Exception {
        mockMvc.perform(login("admin", "wrong-password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("用户名或密码错误"));

        mockMvc.perform(login("disabled", DISABLED_KEY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void blankCredentialsReturn400() throws Exception {
        mockMvc.perform(login("", ""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void bearerTokenAuthorizesOperatorApi() throws Exception {
        String token = tokenOf("viewer", OperatorSeeder.DEMO_KEY_VIEWER);

        mockMvc.perform(get("/api/metrics/summary")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void tamperedTokenIsRejectedWith401() throws Exception {
        String token = tokenOf("admin", OperatorSeeder.DEMO_KEY_ADMIN);

        mockMvc.perform(get("/api/metrics/summary")
                        .header("Authorization", "Bearer " + token + "x"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void legacyOperatorKeyStillWorks() throws Exception {
        mockMvc.perform(get("/api/metrics/summary")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isOk());
    }

    @Test
    void legacySha256PasswordLogsInAndIsUpgraded() throws Exception {
        mockMvc.perform(login("legacy", LEGACY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("AGENT"));

        String upgraded = appUserRepository.findById("u-legacy").orElseThrow().getPasswordHash();
        assertThat(upgraded).startsWith("pbkdf2$");
        assertThat(PasswordHasher.matches(LEGACY_KEY, upgraded)).isTrue();

        // 升级后仍可再次登录
        mockMvc.perform(login("legacy", LEGACY_KEY)).andExpect(status().isOk());
    }

    @Test
    void jwtTeamClaimParticipatesInDataScope() throws Exception {
        String payTicket = ticketService.create("支付组工单", "cust-001");
        ticketService.assign(payTicket, null, PAY_TEAM);

        String payToken = tokenOf("pay-agent", PAY_AGENT_KEY);
        String opsToken = tokenOf("agent", OperatorSeeder.DEMO_KEY_AGENT);

        mockMvc.perform(get("/api/tickets/{id}", payTicket)
                        .header("Authorization", "Bearer " + payToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/tickets/{id}", payTicket)
                        .header("Authorization", "Bearer " + opsToken))
                .andExpect(status().isNotFound());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder login(
            String username, String password) throws Exception {
        return post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new AuthController.LoginRequest(username, password)));
    }

    private String tokenOf(String username, String password) throws Exception {
        return sessionOf(username, password).path("token").asText();
    }

    private String refreshOf(String username, String password) throws Exception {
        return sessionOf(username, password).path("refreshToken").asText();
    }

    private JsonNode sessionOf(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(login(username, password))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }
}
