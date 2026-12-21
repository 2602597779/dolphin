package com.dolphin.ticket.auth;

import com.dolphin.customer.CustomerService;
import com.dolphin.identity.AppUserService;
import com.dolphin.identity.JwtService;
import com.dolphin.identity.Principal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * 统一认证过滤器:解析客户/运营人员凭证,写入 {@link Principal}。
 *
 * <ul>
 *   <li>{@code X-API-Key} → 客户主体(租户身份),保护客户工单接口;</li>
 *   <li>{@code X-Operator-Key} → 运营主体(角色),保护人工池/指标/知识库等运营接口。</li>
 * </ul>
 *
 * <p>保护范围:{@code /api/tickets}、{@code /api/human-tickets}、{@code /api/metrics}、
 * {@code /api/knowledge}、{@code /api/changes}、{@code /api/sla}。告警 webhook、IM 回调
 * 由各自的签名/网络边界保护,本过滤器跳过。
 *
 * <p>安全语义:客户工单接口缺失/错误/已吊销凭证统一 401 + 同一文案,不给探测者反馈差异;
 * 运营接口无凭证时放行到授权拦截器,由 {@code @RequirePermission} 统一返回 401。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthFilter.class);

    /** 鉴权通过后写入 request attribute 的客户身份键(兼容旧代码/旧测试) */
    public static final String CUSTOMER_ID_ATTR = Principal.LEGACY_CUSTOMER_ATTR;

    private static final String CUSTOMER_HEADER = "X-API-Key";
    private static final String OPERATOR_HEADER = "X-Operator-Key";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String TICKET_PATH = "/api/tickets";
    private static final String ERROR_MESSAGE = "认证失败:请提供有效的 X-API-Key";

    private final CustomerService customerService;
    private final AppUserService appUserService;
    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthFilter(CustomerService customerService, AppUserService appUserService,
                            JwtService jwtService, ObjectMapper objectMapper) {
        this.customerService = customerService;
        this.appUserService = appUserService;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !(uri.startsWith(TICKET_PATH)
                || uri.startsWith("/api/human-tickets")
                || uri.startsWith("/api/metrics")
                || uri.startsWith("/api/knowledge")
                || uri.startsWith("/api/changes")
                || uri.startsWith("/api/sla")
                || uri.startsWith("/api/admin"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Principal principal = resolveOperator(request);
        if (principal == null) {
            principal = resolveCustomer(request);
        }

        if (principal != null) {
            request.setAttribute(Principal.ATTR, principal);
            if (principal.isCustomer()) {
                request.setAttribute(CUSTOMER_ID_ATTR, principal.tenantId());
            }
        }

        // 客户工单接口保持原有语义:无有效凭证直接 401(运营 key 同样可用)
        if (principal == null && request.getRequestURI().startsWith(TICKET_PATH)) {
            log.warn("[auth] 拒绝访问: uri={}, 凭证 {}", request.getRequestURI(), "缺失或无效");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", ERROR_MESSAGE)));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private Principal resolveCustomer(HttpServletRequest request) {
        String apiKey = request.getHeader(CUSTOMER_HEADER);
        return customerService.authenticate(apiKey)
                .map(customer -> Principal.customer(customer.id(), customer.name()))
                .orElse(null);
    }

    /**
     * 运营主体解析:优先 {@code Authorization: Bearer <JWT>},无 Bearer 时兼容静态
     * {@code X-Operator-Key}。Bearer 存在但无效时不再回退——避免"坏令牌 + 旧 key"被静默放行。
     */
    private Principal resolveOperator(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, BEARER_PREFIX, 0,
                BEARER_PREFIX.length())) {
            String token = authorization.substring(BEARER_PREFIX.length()).trim();
            return jwtService.parse(token)
                    .map(claims -> Principal.operator(claims.userId(), claims.displayName(),
                            claims.role(), claims.teamId()))
                    .orElse(null);
        }
        String operatorKey = request.getHeader(OPERATOR_HEADER);
        if (operatorKey == null || operatorKey.isBlank()) {
            return null;
        }
        return appUserService.authenticate(operatorKey)
                .map(user -> Principal.operator(user.id(), user.displayName(), user.role(), user.teamId()))
                .orElse(null);
    }
}
