package com.dolphin.ticket.memory;

import java.util.function.Supplier;

/**
 * 诊断/工具调用的线程级租户作用域。
 *
 * <p>模型工具参数里不能出现 tenantId(否则可由模型选择越权查询),因此由调用方
 * 在进入诊断时绑定当前租户,情景记忆工具只读取这个作用域。
 */
public final class IncidentTenantContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private IncidentTenantContext() {
    }

    public static String current() {
        return CURRENT.get();
    }

    public static <T> T call(String tenantId, Supplier<T> action) {
        String previous = CURRENT.get();
        if (tenantId == null || tenantId.isBlank()) {
            CURRENT.remove();
        } else {
            CURRENT.set(tenantId);
        }
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
