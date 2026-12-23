package com.dolphin.identity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 角色 → 权限矩阵回归:固定角色边界,防止后续改动悄悄放大权限。 */
class PermissionMatrixTest {

    @Test
    void customerCanOnlyApproveOwnTicket() {
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.TICKET_APPROVE_OWN)).isTrue();
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.TICKET_APPROVE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.METRICS_READ)).isFalse();
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.HUMAN_CLAIM)).isFalse();
    }

    @Test
    void viewerIsReadOnly() {
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.METRICS_READ)).isTrue();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.HUMAN_LIST)).isTrue();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.HUMAN_CLAIM)).isFalse();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.TICKET_APPROVE)).isFalse();
    }

    @Test
    void agentCanClaimButNotApprove() {
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.HUMAN_CLAIM)).isTrue();
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.HUMAN_RESOLVE_OWN)).isTrue();
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.TICKET_APPROVE)).isFalse();
    }

    @Test
    void approverCanApproveButNotClaim() {
        assertThat(PermissionMatrix.allows(Role.APPROVER, Permission.TICKET_APPROVE)).isTrue();
        assertThat(PermissionMatrix.allows(Role.APPROVER, Permission.HUMAN_CLAIM)).isFalse();
    }

    @Test
    void changePermissionsAreLeastPrivilege() {
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.CHANGE_MANAGE)).isTrue();
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.CHANGE_APPROVE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.APPROVER, Permission.CHANGE_APPROVE)).isTrue();
        assertThat(PermissionMatrix.allows(Role.APPROVER, Permission.CHANGE_MANAGE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.CHANGE_READ)).isTrue();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.CHANGE_MANAGE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.CHANGE_READ)).isTrue();
        assertThat(PermissionMatrix.allows(Role.CUSTOMER, Permission.CHANGE_MANAGE)).isFalse();
    }

    @Test
    void incidentAndPlatformPermissionsAreLeastPrivilege() {
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.INCIDENT_READ)).isTrue();
        assertThat(PermissionMatrix.allows(Role.VIEWER, Permission.INCIDENT_MANAGE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.INCIDENT_MANAGE)).isTrue();
        assertThat(PermissionMatrix.allows(Role.AGENT, Permission.PLATFORM_MANAGE)).isFalse();
        assertThat(PermissionMatrix.allows(Role.ADMIN, Permission.PLATFORM_MANAGE)).isTrue();
    }

    @Test
    void adminHasEveryPermission() {
        for (Permission permission : Permission.values()) {
            assertThat(PermissionMatrix.allows(Role.ADMIN, permission))
                    .as("ADMIN should allow %s", permission).isTrue();
        }
    }

    @Test
    void nullRoleOrPermissionIsDenied() {
        assertThat(PermissionMatrix.allows(null, Permission.METRICS_READ)).isFalse();
        assertThat(PermissionMatrix.allows(Role.ADMIN, null)).isFalse();
    }
}
