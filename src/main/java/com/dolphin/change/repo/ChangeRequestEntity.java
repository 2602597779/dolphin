package com.dolphin.change.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 变更单实体(表 change_request)。
 *
 * <p>状态机是确定性的:变更单只描述「要做什么、影响谁、怎么回滚」,
 * 执行与验证仍走既有确定性链路,LLM 不参与状态流转。
 */
@Entity
@Table(name = "change_request", indexes = {
        @Index(name = "idx_change_request_ticket", columnList = "ticket_id"),
        @Index(name = "idx_change_request_status", columnList = "status")
})
public class ChangeRequestEntity {

    public static final String TYPE_STANDARD = "STANDARD";
    public static final String TYPE_NORMAL = "NORMAL";
    public static final String TYPE_EMERGENCY = "EMERGENCY";

    public static final String RISK_LOW = "LOW";
    public static final String RISK_MEDIUM = "MEDIUM";
    public static final String RISK_HIGH = "HIGH";

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING_APPROVAL = "PENDING_APPROVAL";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_ROLLED_BACK = "ROLLED_BACK";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 关联工单(null=独立计划变更) */
    @Column(name = "ticket_id", length = 64)
    private String ticketId;

    /** 来源动作(工单执行链自动建单;null=人工独立创建) */
    @Column(name = "source_action", length = 64)
    private String sourceAction;

    /** 来源动作目标(实例 ID/订单号/安全组 ID) */
    @Column(name = "source_target", length = 256)
    private String sourceTarget;

    @Column(name = "title", nullable = false, length = 256)
    private String title;

    @Column(name = "description", length = 4096)
    private String description;

    @Column(name = "change_type", nullable = false, length = 32)
    private String changeType;

    @Column(name = "risk_level", nullable = false, length = 16)
    private String riskLevel;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    /** 配置项/资源引用(实例/安全组等) */
    @Column(name = "ci_ref", length = 256)
    private String ciRef;

    @Column(name = "plan", length = 4096)
    private String plan;

    @Column(name = "rollback_plan", length = 4096)
    private String rollbackPlan;

    @Column(name = "requested_by", nullable = false, length = 128)
    private String requestedBy;

    /** 需要通过的不同审批人数(多级/会签) */
    @Column(name = "required_approvals", nullable = false)
    private int requiredApprovals;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verification_note", length = 1024)
    private String verificationNote;

    @Column(name = "rollback_reason", length = 1024)
    private String rollbackReason;

    @Column(name = "result", length = 1024)
    private String result;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChangeRequestEntity() {
    }

    public ChangeRequestEntity(String ticketId, String title, String description, String changeType,
                               String riskLevel, String ciRef, String plan, String rollbackPlan,
                               String requestedBy, int requiredApprovals, Instant scheduledAt,
                               Instant now) {
        this.ticketId = ticketId;
        this.title = title;
        this.description = description;
        this.changeType = changeType;
        this.riskLevel = riskLevel;
        this.ciRef = ciRef;
        this.plan = plan;
        this.rollbackPlan = rollbackPlan;
        this.requestedBy = requestedBy;
        this.requiredApprovals = requiredApprovals;
        this.scheduledAt = scheduledAt;
        this.status = STATUS_DRAFT;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getTicketId() {
        return ticketId;
    }

    public String getSourceAction() {
        return sourceAction;
    }

    public String getSourceTarget() {
        return sourceTarget;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getChangeType() {
        return changeType;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public String getStatus() {
        return status;
    }

    public String getCiRef() {
        return ciRef;
    }

    public String getPlan() {
        return plan;
    }

    public String getRollbackPlan() {
        return rollbackPlan;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    public int getRequiredApprovals() {
        return requiredApprovals;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public String getVerificationNote() {
        return verificationNote;
    }

    public String getRollbackReason() {
        return rollbackReason;
    }

    public String getResult() {
        return result;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setSourceAction(String sourceAction) {
        this.sourceAction = sourceAction;
    }

    public void setSourceTarget(String sourceTarget) {
        this.sourceTarget = sourceTarget;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void setExecutedAt(Instant executedAt) {
        this.executedAt = executedAt;
    }

    public void setVerifiedAt(Instant verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    public void setVerificationNote(String verificationNote) {
        this.verificationNote = verificationNote;
    }

    public void setRollbackReason(String rollbackReason) {
        this.rollbackReason = rollbackReason;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
