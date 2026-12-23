package com.dolphin.identity;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 角色 → 权限矩阵:全系统唯一的授权裁决点。
 *
 * <p>所有 Web 层授权只查这里,不在 Controller 里写散装 if。新增角色/权限时
 * 只改这一张表,并补 {@code PermissionMatrixTest}。
 */
public final class PermissionMatrix {

    private static final Map<Role, Set<Permission>> MATRIX = Map.of(
            Role.CUSTOMER, EnumSet.of(
                    Permission.TICKET_APPROVE_OWN,
                    Permission.KNOWLEDGE_READ,
                    Permission.CHANGE_READ),
            Role.VIEWER, EnumSet.of(
                    Permission.TICKET_READ_ANY,
                    Permission.HUMAN_LIST,
                    Permission.METRICS_READ,
                    Permission.KNOWLEDGE_READ,
                    Permission.CHANGE_READ,
                    Permission.INCIDENT_READ),
            Role.AGENT, EnumSet.of(
                    Permission.TICKET_READ_ANY,
                    Permission.TICKET_ASSIGN,
                    Permission.HUMAN_LIST,
                    Permission.HUMAN_CLAIM,
                    Permission.HUMAN_RESOLVE_OWN,
                    Permission.METRICS_READ,
                    Permission.KNOWLEDGE_READ,
                    Permission.KNOWLEDGE_INGEST,
                    Permission.CHANGE_READ,
                    Permission.CHANGE_MANAGE,
                    Permission.INCIDENT_READ,
                    Permission.INCIDENT_MANAGE),
            Role.APPROVER, EnumSet.of(
                    Permission.TICKET_READ_ANY,
                    Permission.TICKET_APPROVE,
                    Permission.HUMAN_LIST,
                    Permission.METRICS_READ,
                    Permission.KNOWLEDGE_READ,
                    Permission.KNOWLEDGE_REVIEW,
                    Permission.CHANGE_READ,
                    Permission.CHANGE_APPROVE,
                    Permission.INCIDENT_READ,
                    Permission.INCIDENT_MANAGE),
            Role.ADMIN, EnumSet.allOf(Permission.class)
    );

    private PermissionMatrix() {
    }

    public static boolean allows(Role role, Permission permission) {
        if (role == null || permission == null) {
            return false;
        }
        return MATRIX.getOrDefault(role, Set.of()).contains(permission);
    }
}
