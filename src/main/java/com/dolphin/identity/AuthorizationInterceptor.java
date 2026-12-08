package com.dolphin.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Map;

/**
 * Web 层授权拦截器:读 {@link RequirePermission},查 {@link PermissionMatrix}。
 *
 * <p>只覆盖 HTTP 链路;Service 内部调用(定时任务/图节点)不走这里,由 SYSTEM 主体
 * 与显式审计兜底。未认证 401、权限不足 403,响应体与现有错误格式一致。
 */
@Component
public class AuthorizationInterceptor implements HandlerInterceptor {

    private final ObjectMapper objectMapper;

    public AuthorizationInterceptor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws IOException {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }

        RequirePermission required = AnnotatedElementUtils.findMergedAnnotation(
                method.getMethod(), RequirePermission.class);
        if (required == null) {
            required = AnnotatedElementUtils.findMergedAnnotation(
                    method.getBeanType(), RequirePermission.class);
        }
        if (required == null) {
            return true;
        }

        Object attribute = request.getAttribute(Principal.ATTR);
        if (!(attribute instanceof Principal principal)) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED,
                    "未认证:请提供有效的访问凭证");
        }
        if (principal.isSystem()) {
            return true;
        }

        for (Permission permission : required.value()) {
            if (PermissionMatrix.allows(principal.role(), permission)) {
                return true;
            }
        }
        return reject(response, HttpServletResponse.SC_FORBIDDEN, "无权限执行该操作");
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", message)));
        return false;
    }
}
