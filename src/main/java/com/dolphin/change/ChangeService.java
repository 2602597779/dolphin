package com.dolphin.change;

import com.dolphin.change.repo.ChangeApprovalEntity;
import com.dolphin.change.repo.ChangeApprovalRepository;
import com.dolphin.change.repo.ChangeRequestEntity;
import com.dolphin.change.repo.ChangeRequestRepository;
import com.dolphin.identity.NotFoundException;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.auth.AuthorizationService;
import com.dolphin.ticket.infra.audit.AuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 变更管理:工单之外的写操作生命周期。
 *
 * <p>为什么单独建模:重启/退款/放行端口这类动作一旦出错影响面大,不能只有「工单已审批」一层。
 * 变更单把「意图(plan) → 影响面(CI/风险) → 会签(多审批人) → 执行 → 验证 → 回滚」串成
 * 确定性状态机,审批链、执行结果与回滚原因全部留痕。
 *
 * <p>边界:本服务不执行真实云操作;执行/验证由调用方传入结果(演示/编排层负责),
 * 状态机保证未审批不可执行、未执行不可验证、终态不可重复推进。
 */
@Service
public class ChangeService implements com.dolphin.ticket.tool.RecentChangeQuery {

    private static final Logger log = LoggerFactory.getLogger(ChangeService.class);
    private static final Set<String> TYPES = Set.of(
            ChangeRequestEntity.TYPE_STANDARD, ChangeRequestEntity.TYPE_NORMAL,
            ChangeRequestEntity.TYPE_EMERGENCY);
    private static final Set<String> RISKS = Set.of(
            ChangeRequestEntity.RISK_LOW, ChangeRequestEntity.RISK_MEDIUM,
            ChangeRequestEntity.RISK_HIGH);
    /** 未终结状态:同工单同动作的重复准备复用这张单,避免重启/审批重复建单 */
    private static final Set<String> ACTIVE_STATUSES = Set.of(
            ChangeRequestEntity.STATUS_DRAFT, ChangeRequestEntity.STATUS_PENDING_APPROVAL,
            ChangeRequestEntity.STATUS_APPROVED);

    private final ChangeRequestRepository changeRepository;
    private final ChangeApprovalRepository approvalRepository;
    private final AuthorizationService authorizationService;
    private final AuditLogger auditLogger;
    private final Clock clock;

    public ChangeService(ChangeRequestRepository changeRepository,
                         ChangeApprovalRepository approvalRepository,
                         AuthorizationService authorizationService,
                         AuditLogger auditLogger, Clock clock) {
        this.changeRepository = changeRepository;
        this.approvalRepository = approvalRepository;
        this.authorizationService = authorizationService;
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    /** 创建变更的参数(ticketId 可空=独立计划变更) */
    public record CreateCommand(String ticketId, String title, String description, String changeType,
                                String riskLevel, String ciRef, String plan, String rollbackPlan,
                                Integer requiredApprovals, Instant scheduledAt) {
    }

    /** 对外只读视图(不暴露 JPA 实体) */
    public record ChangeView(Long id, String ticketId, String title, String description,
                             String changeType, String riskLevel, String status, String ciRef,
                             String plan, String rollbackPlan, String requestedBy,
                             int requiredApprovals, long approvalCount, long rejectionCount,
                             Instant scheduledAt, Instant executedAt, Instant verifiedAt,
                             String verificationNote, String rollbackReason, String result,
                             Instant createdAt, Instant updatedAt,
                             List<ApprovalView> approvals) {
    }

    /** 单条审批决策视图 */
    public record ApprovalView(String approver, String approverRole, boolean approved,
                               String reason, Instant decidedAt) {
    }

    /** 状态推进结果:ok=false 时由控制器映射为 409 */
    public record OperationResult(boolean ok, String message) {
        static OperationResult ok(String message) {
            return new OperationResult(true, message);
        }

        static OperationResult conflict(String message) {
            return new OperationResult(false, message);
        }
    }

    @Transactional
    public ChangeView create(CreateCommand command, Principal principal) {
        if (command == null || command.title() == null || command.title().isBlank()) {
            throw new IllegalArgumentException("变更标题不能为空");
        }
        String changeType = normalize(command.changeType(), ChangeRequestEntity.TYPE_NORMAL);
        String riskLevel = normalize(command.riskLevel(), ChangeRequestEntity.RISK_MEDIUM);
        if (!TYPES.contains(changeType)) {
            throw new IllegalArgumentException("changeType 必须是 STANDARD/NORMAL/EMERGENCY");
        }
        if (!RISKS.contains(riskLevel)) {
            throw new IllegalArgumentException("riskLevel 必须是 LOW/MEDIUM/HIGH");
        }
        String ticketId = blankToNull(command.ticketId());
        if (ticketId != null) {
            // 关联工单必须对当前主体可见:不能借变更单探测/操作他人工单
            authorizationService.requireTicketVisible(principal, ticketId);
        }
        int required = command.requiredApprovals() == null ? 1 : command.requiredApprovals();
        required = Math.max(1, Math.min(required, 5));

        Instant now = clock.instant();
        ChangeRequestEntity entity = new ChangeRequestEntity(ticketId, command.title().trim(),
                command.description(), changeType, riskLevel, command.ciRef(), command.plan(),
                command.rollbackPlan(), actorOf(principal), required, command.scheduledAt(), now);
        ChangeRequestEntity saved = changeRepository.save(entity);
        audit(keyOf(saved), "change:create", "title=" + saved.getTitle() + " status=DRAFT");
        log.info("[change] 创建变更 id={} ticketId={} type={} risk={} by={}",
                saved.getId(), ticketId, changeType, riskLevel, saved.getRequestedBy());
        return view(saved);
    }

    /**
     * 工单执行链自动建单:需要审批的写操作在进入人工审批前落一张变更单。
     *
     * <p>幂等:同一工单+动作+目标已存在未终结变更时直接复用,不重复建单(重复 resume/重跑图)。
     * 建单即 PENDING_APPROVAL——审批由工单审批链驱动,不允许绕过工单单独提交。
     *
     * @param riskLevel {@link com.dolphin.ticket.action.RiskLevel#name()} 或 LOW/MEDIUM/HIGH
     * @return 变更单 id;参数缺失或建单失败返回 null(调用方 fail-soft,不阻断工单主流程)
     */
    @Transactional
    public Long openForAction(String ticketId, String action, String displayName, String target,
                              String riskLevel, String plan, String rollbackPlan) {
        if (ticketId == null || ticketId.isBlank() || action == null || action.isBlank()) {
            return null;
        }
        String targetKey = blankToEmpty(target);
        var existing = changeRepository
                .findFirstByTicketIdAndSourceActionAndSourceTargetAndStatusInOrderByIdDesc(
                        ticketId, action, targetKey, ACTIVE_STATUSES);
        if (existing.isPresent()) {
            log.debug("[change] 复用活跃变更 ticketId={} action={} target={} changeId={}",
                    ticketId, action, targetKey, existing.get().getId());
            return existing.get().getId();
        }

        String risk = riskOf(riskLevel);
        String changeType = ChangeRequestEntity.RISK_HIGH.equals(risk)
                ? ChangeRequestEntity.TYPE_EMERGENCY : ChangeRequestEntity.TYPE_NORMAL;
        String title = displayName == null || displayName.isBlank()
                ? "工单动作变更: " + action : displayName;
        Instant now = clock.instant();
        ChangeRequestEntity entity = new ChangeRequestEntity(ticketId, title,
                "工单执行链自动创建: action=" + action + " target=" + targetKey,
                changeType, risk, targetKey, plan, rollbackPlan, "system", 1, null, now);
        entity.setSourceAction(action);
        entity.setSourceTarget(targetKey);
        // 审批由工单审批链驱动:建单即待审批,不经过独立 submit
        entity.setStatus(ChangeRequestEntity.STATUS_PENDING_APPROVAL);
        ChangeRequestEntity saved = changeRepository.save(entity);
        audit(ticketId, "change:open", "action=" + action + " target=" + targetKey
                + " risk=" + risk + " changeId=" + saved.getId());
        log.info("[change] 工单执行链建单 ticketId={} action={} target={} type={} risk={}",
                ticketId, action, targetKey, changeType, risk);
        return saved.getId();
    }

    /**
     * 工单审批决策回写变更状态:批准 → APPROVED,驳回 → REJECTED。
     *
     * <p>只处理 PENDING_APPROVAL 的活跃变更,已决策/已终结的重复回调直接忽略(幂等)。
     */
    @Transactional
    public void applyTicketDecision(String ticketId, boolean approved, String approver, String reason) {
        if (ticketId == null || ticketId.isBlank()) {
            return;
        }
        var found = changeRepository.findFirstByTicketIdAndStatusInOrderByIdDesc(ticketId, ACTIVE_STATUSES);
        if (found.isEmpty()) {
            return;
        }
        ChangeRequestEntity entity = found.get();
        if (!ChangeRequestEntity.STATUS_PENDING_APPROVAL.equals(entity.getStatus())) {
            log.debug("[change] 变更已越过待审批,忽略工单决策 ticketId={} status={}",
                    ticketId, entity.getStatus());
            return;
        }
        String who = approver == null || approver.isBlank() ? "system" : approver;
        if (approvalRepository.findByChangeIdAndApprover(entity.getId(), who).isEmpty()) {
            approvalRepository.save(new ChangeApprovalEntity(entity.getId(), who, null, approved,
                    reason, clock.instant()));
        }
        entity.setStatus(approved ? ChangeRequestEntity.STATUS_APPROVED
                : ChangeRequestEntity.STATUS_REJECTED);
        entity.setUpdatedAt(clock.instant());
        changeRepository.save(entity);
        audit(ticketId, approved ? "change:approved-by-ticket" : "change:rejected-by-ticket",
                "action=" + entity.getSourceAction() + " approver=" + who + " reason=" + reason);
        log.info("[change] 工单审批回写 ticketId={} changeId={} approved={} approver={}",
                ticketId, entity.getId(), approved, who);
    }

    /**
     * 工单执行结果回写变更状态:SUCCESS/SKIPPED → SUCCEEDED,其余 → FAILED。
     *
     * <p>只处理 APPROVED 的活跃变更;无变更(免审批动作)或已终结时直接忽略(幂等)。
     */
    @Transactional
    public void applyExecutionResult(String ticketId, boolean success, String result) {
        if (ticketId == null || ticketId.isBlank()) {
            return;
        }
        var found = changeRepository.findFirstByTicketIdAndStatusInOrderByIdDesc(ticketId, ACTIVE_STATUSES);
        if (found.isEmpty()) {
            return;
        }
        ChangeRequestEntity entity = found.get();
        if (!ChangeRequestEntity.STATUS_APPROVED.equals(entity.getStatus())) {
            log.debug("[change] 变更不在 APPROVED,忽略执行结果 ticketId={} status={}",
                    ticketId, entity.getStatus());
            return;
        }
        Instant now = clock.instant();
        entity.setStatus(success ? ChangeRequestEntity.STATUS_SUCCEEDED
                : ChangeRequestEntity.STATUS_FAILED);
        entity.setExecutedAt(now);
        entity.setResult(result);
        entity.setUpdatedAt(now);
        changeRepository.save(entity);
        audit(ticketId, success ? "change:succeeded-by-ticket" : "change:failed-by-ticket",
                "action=" + entity.getSourceAction() + " result=" + result);
        log.info("[change] 工单执行回写 ticketId={} changeId={} status={}",
                ticketId, entity.getId(), entity.getStatus());
    }

    @Transactional(readOnly = true)
    public List<ChangeView> list(String status, String ticketId, Principal principal) {
        String filter = blankToNull(ticketId);
        if (filter != null) {
            authorizationService.requireTicketVisible(principal, filter);
        }
        List<ChangeRequestEntity> rows;
        if (filter != null) {
            rows = changeRepository.findByTicketIdOrderByIdDesc(filter);
        } else if (blankToNull(status) != null) {
            rows = changeRepository.findTop100ByStatusOrderByIdDesc(status.trim());
        } else {
            rows = changeRepository.findTop100ByOrderByIdDesc();
        }
        return rows.stream()
                .filter(row -> visible(principal, row))
                .map(this::view)
                .toList();
    }

    /**
     * Agent 只读工具:按 CI 回查时间窗内的近期变更。
     *
     * <p>不走工单可见性(内部诊断工具,只返回摘要,不暴露审批链/回滚原因);
     * 由调用方(诊断 Agent)把结果作为证据。
     */
    @Transactional(readOnly = true)
    public List<ChangeSummary> recentForCi(String ciRef, Instant since) {
        if (ciRef == null || ciRef.isBlank()) {
            return List.of();
        }
        return changeRepository.findTop20ByCiRefAndCreatedAtAfterOrderByIdDesc(
                        ciRef.trim(), since == null ? Instant.EPOCH : since).stream()
                .map(e -> new ChangeSummary(e.getId(), e.getTicketId(), e.getTitle(),
                        e.getStatus(), e.getRiskLevel(), e.getCreatedAt(), e.getExecutedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ChangeView get(Long id, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        return view(entity);
    }

    @Transactional
    public OperationResult submit(Long id, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        if (!ChangeRequestEntity.STATUS_DRAFT.equals(entity.getStatus())) {
            return OperationResult.conflict("只有 DRAFT 状态的变更可以提交审批: " + entity.getStatus());
        }
        entity.setStatus(ChangeRequestEntity.STATUS_PENDING_APPROVAL);
        entity.setUpdatedAt(clock.instant());
        changeRepository.save(entity);
        audit(keyOf(entity), "change:submit", "status=PENDING_APPROVAL required="
                + entity.getRequiredApprovals());
        return OperationResult.ok("已提交审批");
    }

    /**
     * 审批:任一驳回立即 REJECTED;批准人数达到 requiredApprovals 才 APPROVED。
     * 同一审批人重复决策返回冲突(不能刷批准数)。
     */
    @Transactional
    public OperationResult approve(Long id, boolean approved, String reason, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        if (!ChangeRequestEntity.STATUS_PENDING_APPROVAL.equals(entity.getStatus())) {
            return OperationResult.conflict("只有 PENDING_APPROVAL 状态的变更可以审批: "
                    + entity.getStatus());
        }
        String approver = actorOf(principal);
        if (approver.equals(entity.getRequestedBy())
                && (principal == null || principal.role() != Role.ADMIN)) {
            return OperationResult.conflict("变更发起人不能审批自己提交的变更");
        }
        if (approvalRepository.findByChangeIdAndApprover(id, approver).isPresent()) {
            return OperationResult.conflict("该审批人已对本变更决策: " + approver);
        }
        approvalRepository.save(new ChangeApprovalEntity(id, approver,
                principal == null || principal.role() == null ? null : principal.role().name(),
                approved, reason, clock.instant()));
        entity.setUpdatedAt(clock.instant());
        if (!approved) {
            entity.setStatus(ChangeRequestEntity.STATUS_REJECTED);
            changeRepository.save(entity);
            audit(keyOf(entity), "change:reject", "approver=" + approver + " reason=" + reason);
            return OperationResult.ok("已驳回");
        }
        long approvals = approvalRepository.countByChangeIdAndApprovedTrue(id);
        if (approvals >= entity.getRequiredApprovals()) {
            entity.setStatus(ChangeRequestEntity.STATUS_APPROVED);
            changeRepository.save(entity);
            audit(keyOf(entity), "change:approved", "approvers=" + approvals
                    + "/" + entity.getRequiredApprovals());
            return OperationResult.ok("审批通过");
        }
        changeRepository.save(entity);
        audit(keyOf(entity), "change:approve", "approver=" + approver + " approvals="
                + approvals + "/" + entity.getRequiredApprovals());
        return OperationResult.ok("已记录审批,待其余审批人");
    }

    /** 执行:仅 APPROVED 可执行;结果由调用方传入并落库 */
    @Transactional
    public OperationResult execute(Long id, boolean success, String result, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        if (!ChangeRequestEntity.STATUS_APPROVED.equals(entity.getStatus())) {
            return OperationResult.conflict("只有 APPROVED 状态的变更可以执行: " + entity.getStatus());
        }
        Instant now = clock.instant();
        entity.setStatus(success ? ChangeRequestEntity.STATUS_SUCCEEDED
                : ChangeRequestEntity.STATUS_FAILED);
        entity.setExecutedAt(now);
        entity.setResult(result);
        entity.setUpdatedAt(now);
        changeRepository.save(entity);
        audit(keyOf(entity), success ? "change:executed" : "change:failed",
                "result=" + result + " by=" + actorOf(principal));
        return OperationResult.ok(success ? "变更执行成功" : "变更执行失败,可按回滚计划处置");
    }

    /** 验证:仅 SUCCEEDED 可验证;只记录验证结论,不改变执行状态 */
    @Transactional
    public OperationResult verify(Long id, String note, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        if (!ChangeRequestEntity.STATUS_SUCCEEDED.equals(entity.getStatus())) {
            return OperationResult.conflict("只有 SUCCEEDED 状态的变更可以验证: " + entity.getStatus());
        }
        if (entity.getVerifiedAt() != null) {
            return OperationResult.conflict("该变更已验证过: " + entity.getVerifiedAt());
        }
        Instant now = clock.instant();
        entity.setVerifiedAt(now);
        entity.setVerificationNote(note);
        entity.setUpdatedAt(now);
        changeRepository.save(entity);
        audit(keyOf(entity), "change:verified", "note=" + note + " by=" + actorOf(principal));
        return OperationResult.ok("验证结论已记录");
    }

    /** 回滚:SUCCEEDED/FAILED 均可回滚,原因必填 */
    @Transactional
    public OperationResult rollback(Long id, String reason, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        if (!ChangeRequestEntity.STATUS_SUCCEEDED.equals(entity.getStatus())
                && !ChangeRequestEntity.STATUS_FAILED.equals(entity.getStatus())) {
            return OperationResult.conflict("只有 SUCCEEDED/FAILED 状态的变更可以回滚: "
                    + entity.getStatus());
        }
        if (reason == null || reason.isBlank()) {
            return OperationResult.conflict("回滚原因不能为空");
        }
        entity.setStatus(ChangeRequestEntity.STATUS_ROLLED_BACK);
        entity.setRollbackReason(reason);
        entity.setUpdatedAt(clock.instant());
        changeRepository.save(entity);
        audit(keyOf(entity), "change:rolled-back", "reason=" + reason + " by=" + actorOf(principal));
        return OperationResult.ok("已回滚");
    }

    /** 取消:未进入执行终态的变更可取消 */
    @Transactional
    public OperationResult cancel(Long id, String reason, Principal principal) {
        ChangeRequestEntity entity = requireVisible(id, principal);
        String status = entity.getStatus();
        if (!ChangeRequestEntity.STATUS_DRAFT.equals(status)
                && !ChangeRequestEntity.STATUS_PENDING_APPROVAL.equals(status)
                && !ChangeRequestEntity.STATUS_APPROVED.equals(status)) {
            return OperationResult.conflict("当前状态不可取消: " + status);
        }
        entity.setStatus(ChangeRequestEntity.STATUS_CANCELLED);
        entity.setResult(reason);
        entity.setUpdatedAt(clock.instant());
        changeRepository.save(entity);
        audit(keyOf(entity), "change:cancelled", "reason=" + reason + " by=" + actorOf(principal));
        return OperationResult.ok("已取消");
    }

    private ChangeRequestEntity requireVisible(Long id, Principal principal) {
        ChangeRequestEntity entity = changeRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("变更不存在: " + id));
        if (!visible(principal, entity)) {
            throw new NotFoundException("变更不存在: " + id);
        }
        return entity;
    }

    private boolean visible(Principal principal, ChangeRequestEntity entity) {
        if (principal == null || principal.isSystem() || principal.role() == Role.ADMIN) {
            return true;
        }
        String ticketId = entity.getTicketId();
        if (ticketId == null || ticketId.isBlank()) {
            // 独立计划变更不归属任何客户;客户不可见
            return !principal.isCustomer();
        }
        return authorizationService.visibleTicket(principal, ticketId).isPresent();
    }

    private ChangeView view(ChangeRequestEntity entity) {
        List<ChangeApprovalEntity> approvals = approvalRepository.findByChangeIdOrderByIdAsc(entity.getId());
        long approvalCount = approvals.stream().filter(ChangeApprovalEntity::isApproved).count();
        long rejectionCount = approvals.size() - approvalCount;
        return new ChangeView(entity.getId(), entity.getTicketId(), entity.getTitle(),
                entity.getDescription(), entity.getChangeType(), entity.getRiskLevel(),
                entity.getStatus(), entity.getCiRef(), entity.getPlan(), entity.getRollbackPlan(),
                entity.getRequestedBy(), entity.getRequiredApprovals(), approvalCount, rejectionCount,
                entity.getScheduledAt(), entity.getExecutedAt(), entity.getVerifiedAt(),
                entity.getVerificationNote(), entity.getRollbackReason(), entity.getResult(),
                entity.getCreatedAt(), entity.getUpdatedAt(),
                approvals.stream().map(a -> new ApprovalView(a.getApprover(), a.getApproverRole(),
                        a.isApproved(), a.getReason(), a.getDecidedAt())).toList());
    }

    private void audit(String key, String action, String params) {
        auditLogger.log(key, action, params);
    }

    private static String normalize(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim().toUpperCase();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /** 动作风险级别 → 变更风险档:READ_ONLY→LOW, WRITE→MEDIUM, FINANCIAL→HIGH */
    private static String riskOf(String riskLevel) {
        String raw = normalize(riskLevel, ChangeRequestEntity.RISK_MEDIUM);
        return switch (raw) {
            case "READ_ONLY", ChangeRequestEntity.RISK_LOW -> ChangeRequestEntity.RISK_LOW;
            case "FINANCIAL", ChangeRequestEntity.RISK_HIGH -> ChangeRequestEntity.RISK_HIGH;
            default -> ChangeRequestEntity.RISK_MEDIUM;
        };
    }

    private static String actorOf(Principal principal) {
        if (principal == null) {
            return "system";
        }
        return principal.displayName() == null || principal.displayName().isBlank()
                ? principal.id() : principal.displayName();
    }

    private static String keyOf(ChangeRequestEntity entity) {
        return entity.getTicketId() == null ? "change/" + entity.getId() : entity.getTicketId();
    }
}
