package com.dolphin.identity;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 从请求上下文解析安全主体。
 *
 * <p>迁移兼容:旧测试/旧代码只写 {@code customerId} attribute 时,按客户主体兜底;
 * 两者都没有则视为 SYSTEM(仅限直调测试/内部渠道,HTTP 链路由过滤器保证有主体)。
 */
public final class Principals {

    private Principals() {
    }

    public static Principal from(HttpServletRequest request) {
        if (request == null) {
            return Principal.system();
        }
        Object principal = request.getAttribute(Principal.ATTR);
        if (principal instanceof Principal value) {
            return value;
        }
        Object customerId = request.getAttribute(Principal.LEGACY_CUSTOMER_ATTR);
        if (customerId instanceof String id && !id.isBlank()) {
            return Principal.customer(id, id);
        }
        return Principal.system();
    }
}
