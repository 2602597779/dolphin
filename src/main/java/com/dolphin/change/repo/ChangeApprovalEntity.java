package com.dolphin.change.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * 变更审批链的一行决策(表 change_approval)。
 *
 * <p>(change_id, approver) 唯一:同一审批人对同一变更只能落一次决策,
 * 重复提交返回冲突,避免刷批准数绕过会签门槛。
 */
@Entity
@Table(name = "change_approval",
        indexes = @Index(name = "idx_change_approval_change", columnList = "change_id"),
        uniqueConstraints = @UniqueConstraint(name = "uk_change_approval_change_approver",
                columnNames = {"change_id", "approver"}))
public class ChangeApprovalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "change_id", nullable = false)
    private Long changeId;

    @Column(name = "approver", nullable = false, length = 128)
    private String approver;

    @Column(name = "approver_role", length = 32)
    private String approverRole;

    @Column(name = "approved", nullable = false)
    private boolean approved;

    @Column(name = "reason", length = 1024)
    private String reason;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    protected ChangeApprovalEntity() {
    }

    public ChangeApprovalEntity(Long changeId, String approver, String approverRole,
                                boolean approved, String reason, Instant decidedAt) {
        this.changeId = changeId;
        this.approver = approver;
        this.approverRole = approverRole;
        this.approved = approved;
        this.reason = reason;
        this.decidedAt = decidedAt;
    }

    public Long getId() {
        return id;
    }

    public Long getChangeId() {
        return changeId;
    }

    public String getApprover() {
        return approver;
    }

    public String getApproverRole() {
        return approverRole;
    }

    public boolean isApproved() {
        return approved;
    }

    public String getReason() {
        return reason;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }
}
