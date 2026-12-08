package com.dolphin.identity;

/**
 * 安全主体类型:客户(租户)、运营人员、系统内部。
 *
 * <p>客户与运营人员是两套身份,不混用:客户由 X-API-Key 识别,归属租户;
 * 运营人员由 X-Operator-Key 识别,携带角色;系统内部(定时任务/图节点/直调测试)为 SYSTEM。
 */
public enum PrincipalType {
    CUSTOMER,
    OPERATOR,
    SYSTEM
}
