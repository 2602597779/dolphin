package com.dolphin.ratelimit;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Redis 故障降级:local=继续用本地计数;deny=直接拒绝。 */
class RateLimitFilterFailoverTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC);
    private final RateLimitStore broken = (key, ttl) -> {
        throw new IllegalStateException("redis down");
    };

    @Test
    void fallsBackToLocalCountersWhenStoreFails() throws Exception {
        RateLimitFilter filter = filter("local");
        Principal viewer = Principal.operator("op-1", "运营", Role.VIEWER);

        assertThat(call(filter, viewer)).isEqualTo(200);
        assertThat(call(filter, viewer)).isEqualTo(429);
    }

    @Test
    void deniesWhenFallbackPolicyIsDeny() throws Exception {
        RateLimitFilter filter = filter("deny");

        MockHttpServletResponse response = callRaw(filter,
                Principal.operator("op-2", "运营", Role.VIEWER));

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getContentAsString()).contains("限流服务暂不可用");
    }

    private RateLimitFilter filter(String fallback) {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setCapacity(1);
        properties.setWindow(Duration.ofMinutes(1));
        properties.setFallback(fallback);
        return new RateLimitFilter(properties, broken, new SimpleMeterRegistry(),
                new ObjectMapper(), clock);
    }

    private int call(RateLimitFilter filter, Principal principal) throws Exception {
        return callRaw(filter, principal).getStatus();
    }

    private MockHttpServletResponse callRaw(RateLimitFilter filter, Principal principal) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/metrics/summary");
        request.setAttribute(Principal.ATTR, principal);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
