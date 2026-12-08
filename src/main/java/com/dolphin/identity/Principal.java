package com.dolphin.identity;

/**
 * 安全主体:一次请求"是谁在操作"的唯一权威来源。
 *
 * <p>认证过滤器解析凭证后写入 request attribute;Controller/审计只从这里取身份,
 * 不再信任请求体里的 approver/owner 字段。
 */
public record Principal(
        String id,
        PrincipalType type,
        Role role,
        String tenantId,
        String teamId,
        String displayName
) {

    /** 认证通过后写入 request attribute 的键 */
    public static final String ATTR = "dolphin.principal";

    /** 兼容旧代码/旧测试的客户归属 attribute(值等于 tenantId) */
    public static final String LEGACY_CUSTOMER_ATTR = "customerId";

    public static Principal customer(String tenantId, String displayName) {
        return new Principal(tenantId, PrincipalType.CUSTOMER, Role.CUSTOMER, tenantId, null,
                displayName == null || displayName.isBlank() ? tenantId : displayName);
    }

    public static Principal operator(String id, String displayName, Role role) {
        return operator(id, displayName, role, null);
    }

    public static Principal operator(String id, String displayName, Role role, String teamId) {
        return new Principal(id, PrincipalType.OPERATOR, role, null, teamId,
                displayName == null || displayName.isBlank() ? id : displayName);
    }

    public static Principal system() {
        return new Principal("system", PrincipalType.SYSTEM, Role.ADMIN, null, null, "system");
    }

    public boolean isCustomer() {
        return type == PrincipalType.CUSTOMER;
    }

    public boolean isOperator() {
        return type == PrincipalType.OPERATOR;
    }

    public boolean isSystem() {
        return type == PrincipalType.SYSTEM;
    }
}
