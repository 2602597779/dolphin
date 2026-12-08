package com.dolphin.ratelimit;

import com.dolphin.identity.Principal;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * API 限流过滤器:按凭证做固定窗口计数,超限 429。
 *
 * <p>顺序:在 {@code ApiKeyAuthFilter} 之后执行({@code @Order} 更大),因此能拿到
 * {@link Principal} 作为限流键——客户按租户、运营按人员,未认证请求按来源 IP 兜底。
 *
 * <p>保护范围与认证过滤器一致(客户工单/人工池/指标/知识库/SLA),告警 webhook 与
 * IM 回调不在此限流(它们有各自的签名与网络边界)。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimitProperties properties;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** 固定窗口计数:key → 当前窗口 */
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /** 租户每日提交配额:tenantId|yyyy-MM-dd → 已提交数 */
    private final Map<String, Long> dailySubmits = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties, MeterRegistry meterRegistry,
                           ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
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

        long now = clock.millis();
        Window window = windows.compute(key, (k, old) ->
                old == null || now >= old.resetAt()
                        ? new Window(1, now + properties.getWindow().toMillis())
                        : new Window(old.count() + 1, old.resetAt()));
        if (window.count() > properties.getCapacity()) {
            reject(response, "请求过于频繁,请稍后重试", window.resetAt(), "api");
            return;
        }

        if (isSubmit(request) && principal != null && principal.isCustomer()
                && properties.getTenantDailyQuota() > 0) {
            String day = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).toString();
            String quotaKey = principal.tenantId() + "|" + day;
            long used = dailySubmits.merge(quotaKey, 1L, Long::sum);
            if (used > properties.getTenantDailyQuota()) {
                reject(response, "今日工单提交配额已用尽,请明日再试", -1, "tenant-quota");
                return;
            }
        }

        cleanupIfNeeded(now);
        filterChain.doFilter(request, response);
    }

    private static Principal principal(HttpServletRequest request) {
        Object value = request.getAttribute(Principal.ATTR);
        return value instanceof Principal p ? p : null;
    }

    private static boolean isSubmit(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && "/api/tickets/submit".equals(request.getRequestURI());
    }

    private void reject(HttpServletResponse response, String message, long resetAt, String scope)
            throws IOException {
        Counter.builder("dolphin.rate.limit.rejected")
                .description("被限流拒绝的请求数")
                .tag("scope", scope)
                .register(meterRegistry)
                .increment();
        if (resetAt > 0) {
            long retryAfter = Math.max(1, (resetAt - clock.millis()) / 1000);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
        }
        response.setStatus(429);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", message)));
    }

    /** 防止长期运行后 map 无限增长:超过阈值时清理已过期窗口 */
    private void cleanupIfNeeded(long now) {
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(e -> now >= e.getValue().resetAt());
        }
        if (dailySubmits.size() > 10_000) {
            String today = LocalDate.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).toString();
            dailySubmits.keySet().removeIf(k -> !k.endsWith(today));
        }
    }

    /** 固定窗口:窗口内计数 + 重置时刻(epoch millis) */
    private record Window(long count, long resetAt) {
    }
}
