package com.dolphin.ratelimit;

import com.dolphin.identity.Principal;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 限流过滤器回归:固定窗口放行/拒绝、窗口重置、租户每日配额、非保护路径放行。
 */
class RateLimitFilterTest {

    private MutableClock clock;
    private RateLimitProperties properties;
    private SimpleMeterRegistry registry;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
        properties = new RateLimitProperties();
        properties.setCapacity(2);
        properties.setWindow(Duration.ofMinutes(1));
        properties.setTenantDailyQuota(1);
        registry = new SimpleMeterRegistry();
        filter = new RateLimitFilter(properties, registry, new ObjectMapper(), clock);
    }

    @Test
    void thirdRequestInSameWindowIsRejectedWithRetryAfter() throws Exception {
        assertThat(call("/api/metrics/summary", Principal.operator("op-1", "运营1",
                com.dolphin.identity.Role.VIEWER))).isEqualTo(200);
        assertThat(call("/api/metrics/summary", Principal.operator("op-1", "运营1",
                com.dolphin.identity.Role.VIEWER))).isEqualTo(200);

        MockHttpServletResponse rejected = callRaw("/api/metrics/summary",
                Principal.operator("op-1", "运营1", com.dolphin.identity.Role.VIEWER));
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isNotBlank();
        assertThat(rejected.getContentAsString()).contains("请求过于频繁");
        assertThat(registry.get("dolphin.rate.limit.rejected").tag("scope", "api")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void windowResetsAfterConfiguredDuration() throws Exception {
        Principal viewer = Principal.operator("op-2", "运营2", com.dolphin.identity.Role.VIEWER);
        assertThat(call("/api/metrics/summary", viewer)).isEqualTo(200);
        assertThat(call("/api/metrics/summary", viewer)).isEqualTo(200);
        assertThat(call("/api/metrics/summary", viewer)).isEqualTo(429);

        clock.advance(Duration.ofMinutes(1));

        assertThat(call("/api/metrics/summary", viewer)).isEqualTo(200);
    }

    @Test
    void tenantDailyQuotaRejectsSecondSubmit() throws Exception {
        Principal customer = Principal.customer("cust-001", "客户A");
        assertThat(call("/api/tickets/submit", customer)).isEqualTo(200);

        MockHttpServletResponse rejected = callRaw("/api/tickets/submit", customer);
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentAsString()).contains("配额已用尽");
        assertThat(registry.get("dolphin.rate.limit.rejected").tag("scope", "tenant-quota")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void differentCredentialsHaveIndependentWindows() throws Exception {
        assertThat(call("/api/metrics/summary", Principal.operator("op-a", "A",
                com.dolphin.identity.Role.VIEWER))).isEqualTo(200);
        assertThat(call("/api/metrics/summary", Principal.operator("op-a", "A",
                com.dolphin.identity.Role.VIEWER))).isEqualTo(200);
        assertThat(call("/api/metrics/summary", Principal.operator("op-b", "B",
                com.dolphin.identity.Role.VIEWER))).isEqualTo(200);
    }

    @Test
    void unprotectedPathIsNotLimited() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(call("/actuator/health", null)).isEqualTo(200);
        }
    }

    private int call(String uri, Principal principal) throws Exception {
        return callRaw(uri, principal).getStatus();
    }

    private MockHttpServletResponse callRaw(String uri, Principal principal) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        if ("/api/tickets/submit".equals(uri)) {
            request.setMethod("POST");
        }
        if (principal != null) {
            request.setAttribute(Principal.ATTR, principal);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    /** 可推进时钟:验证窗口重置,不依赖真实睡眠 */
    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
