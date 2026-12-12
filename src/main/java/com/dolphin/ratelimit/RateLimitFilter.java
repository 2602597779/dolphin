package com.dolphin.ratelimit;

import com.dolphin.identity.Principal;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * API 限流过滤器:按凭证做固定窗口计数,超限 429。
 *
 * <p>顺序:在 {@code ApiKeyAuthFilter} 之后执行({@code @Order} 更大),因此能拿到
 * {@link Principal} 作为限流键——客户按租户、运营按人员,未认证请求按来源 IP 兜底。
 *
 * <p>计数存储由 {@link RateLimitStore} 决定:默认进程内单实例精确;配置
 * {@code dolphin.rate-limit.store=redis} 后为多实例共享。Redis 故障按
 * {@code fallback=local|deny} 降级本地或拒绝。
 *
 * <p>保护范围与认证过滤器一致(客户工单/人工池/指标/知识库/SLA),告警 webhook 与
 * IM 回调不在此限流(它们有各自的签名与网络边界)。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimitProperties properties;
    private final RateLimitStore store;
    private final LocalRateLimitStore fallbackStore;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** 兼容既有单测/手工构造:使用进程内本地计数。 */
    public RateLimitFilter(RateLimitProperties properties, MeterRegistry meterRegistry,
                           ObjectMapper objectMapper, Clock clock) {
        this(properties, new LocalRateLimitStore(clock), meterRegistry, objectMapper, clock);
    }

    @Autowired
    public RateLimitFilter(RateLimitProperties properties, RateLimitStore store,
                           MeterRegistry meterRegistry, ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.fallbackStore = new LocalRateLimitStore(clock);
        this.meterRegistry = meterRegistry;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        String uri = request.getRequestURI();
        return !(uri.startsWith("/api/tickets")
                || uri.startsWith("/api/human-tickets")
                || uri.startsWith("/api/metrics")
                || uri.startsWith("/api/knowledge")
                || uri.startsWith("/api/sla"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Principal principal = principal(request);
        String key = principal == null
                ? "ip:" + request.getRemoteAddr()
                : principal.type().name() + ":" + principal.id();

        try {
            RateLimitStore.Result window = increment("api:" + key, properties.getWindow());
            if (window.count() > properties.getCapacity()) {
                reject(response, "请求过于频繁,请稍后重试", window.ttlMillis(), "api");
                return;
            }

            if (isSubmit(request) && principal != null && principal.isCustomer()
                    && properties.getTenantDailyQuota() > 0) {
                String day = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).toString();
                RateLimitStore.Result quota = increment(
                        "tenant:" + principal.tenantId() + ":" + day, untilEndOfDay());
                if (quota.count() > properties.getTenantDailyQuota()) {
                    reject(response, "今日工单提交配额已用尽,请明日再试", quota.ttlMillis(), "tenant-quota");
                    return;
                }
            }
        } catch (RateLimitUnavailableException e) {
            log.error("[rate-limit] 计数存储不可用且策略=deny: {}", e.getMessage());
            reject(response, "限流服务暂不可用,请稍后重试", 0, "store-error");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private RateLimitStore.Result increment(String key, Duration ttl) {
        try {
            return store.increment(key, ttl);
        } catch (RuntimeException e) {
            if ("deny".equalsIgnoreCase(properties.getFallback())) {
                throw new RateLimitUnavailableException(e.getMessage());
            }
            log.warn("[rate-limit] 计数存储不可用,降级本地计数: {}", e.getMessage());
            return fallbackStore.increment(key, ttl);
        }
    }

    private Duration untilEndOfDay() {
        Duration remaining = Duration.between(clock.instant(),
                LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).plusDays(1)
                        .atStartOfDay(ZoneOffset.UTC).toInstant());
        return remaining.isNegative() || remaining.isZero() ? Duration.ofSeconds(1) : remaining;
    }

    private static Principal principal(HttpServletRequest request) {
        Object value = request.getAttribute(Principal.ATTR);
        return value instanceof Principal p ? p : null;
    }

    private static boolean isSubmit(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && "/api/tickets/submit".equals(request.getRequestURI());
    }

    private void reject(HttpServletResponse response, String message, long retryAfterMillis, String scope)
            throws IOException {
        Counter.builder("dolphin.rate.limit.rejected")
                .description("被限流拒绝的请求数")
                .tag("scope", scope)
                .register(meterRegistry)
                .increment();
        if (retryAfterMillis > 0) {
            long retryAfter = Math.max(1, retryAfterMillis / 1000);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
        }
        response.setStatus(429);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", message)));
    }

    /** Redis 不可用且策略=deny */
    private static final class RateLimitUnavailableException extends RuntimeException {
        private RateLimitUnavailableException(String message) {
            super(message);
        }
    }
}
