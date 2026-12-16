package com.dolphin.ticket.service;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.knowledge.KnowledgeArticleService;
import com.dolphin.ticket.repo.HumanTaskEntity;
import com.dolphin.ticket.repo.HumanTaskRepository;
import com.dolphin.ticket.routing.TicketRouter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 人工工单池(最小实现):图编排的 escalateHuman 节点把转人工工单落队列,
 * 人工专员通过 REST 认领/完结,替代原先的"骨架占位"文案。
 *
 * <p>生命周期:WAITING(待认领)→ CLAIMED(处理中)→ RESOLVED(完结,工单转 CLOSED)。
 * P0 起落库(H2 文件/mysql profile),重启后人工队列完好;{@link HumanTask} record 保留为对外 DTO。
 * TODO:接真实人工工单系统(如飞书任务/客服台)。
 */
@Component
public class HumanTicketPool {

    public static final String STATUS_WAITING = "WAITING";
    public static final String STATUS_CLAIMED = "CLAIMED";
    public static final String STATUS_RESOLVED = "RESOLVED";

    /** 一条人工任务(对外只读 DTO,时间由实体 Instant 序列化为 ISO-8601 字符串) */
    public record HumanTask(String ticketId, String reason, String detail, String status,
                            String owner, String resolvedBy, String createdAt, String updatedAt) {
    }

    private final HumanTaskRepository repository;
    private final AuditLogger auditLogger;
    private final TicketService ticketService;
    private final ConversationService conversationService;
    private final TicketRouter ticketRouter;
    private final QualityReviewService qualityReviewService;
    private final KnowledgeArticleService knowledgeArticleService;
    private final ApplicationEventPublisher events;

    public HumanTicketPool(HumanTaskRepository repository, AuditLogger auditLogger, TicketService ticketService,
                           ConversationService conversationService, TicketRouter ticketRouter,
                           QualityReviewService qualityReviewService,
                           KnowledgeArticleService knowledgeArticleService,
                           ApplicationEventPublisher events) {
        this.repository = repository;
        this.auditLogger = auditLogger;
        this.ticketService = ticketService;
        this.conversationService = conversationService;
        this.ticketRouter = ticketRouter;
        this.qualityReviewService = qualityReviewService;
        this.knowledgeArticleService = knowledgeArticleService;
        this.events = events;
    }

    /** 转人工落队列(同工单重复落队以最新一次为准:整行覆盖,状态回到 WAITING) */
    public HumanTask add(String ticketId, String reason, String detail) {
        // 转人工前先按技能规则路由:命中即落团队/处理人,未命中保持共享池待认领
        ticketRouter.route(ticketId).ifPresent(assignment -> {
            ticketService.assign(ticketId, assignment.assignee(), assignment.teamId());
            auditLogger.log(ticketId, "routing:assigned",
                    "team=" + assignment.teamId() + " assignee=" + assignment.assignee());
        });
        Instant now = Instant.now();
        repository.save(new HumanTaskEntity(ticketId, reason, detail, STATUS_WAITING, "", now, now));
        auditLogger.log(ticketId, "human-pool", "入队 reason=" + reason);
        return get(ticketId).orElseThrow();
    }

    /** 按 status 过滤,按更新时间倒序(全量视角,内部/测试用) */
    public List<HumanTask> list(String status) {
        List<HumanTaskEntity> entities = (status == null || status.isBlank())
                ? repository.findAllByOrderByUpdatedAtDesc()
                : repository.findByStatusIgnoreCaseOrderByUpdatedAtDesc(status);
        return entities.stream().map(HumanTicketPool::toDto).toList();
    }

    /**
     * 运营 team 视角:本 team 的人工任务 + 工单未指派 team 的共享任务;
     * 跨 team 已指派任务不可见。ADMIN/SYSTEM 全量。
     *
     * <p>任务本身不冗余 team_id,按关联工单的 team_id 判定(与工单数据范围同一口径)。
     */
    public List<HumanTask> list(String status, Principal principal) {
        List<HumanTask> tasks = list(status);
        if (principal == null || principal.isSystem() || principal.role() == Role.ADMIN) {
            return tasks;
        }
        String teamId = principal.teamId();
        return tasks.stream()
                .filter(task -> ticketService.get(task.ticketId())
                        .map(ticket -> ticket.teamId() == null || ticket.teamId().isBlank()
                                || ticket.teamId().equals(teamId))
                        .orElse(false))
                .toList();
    }

    public Optional<HumanTask> get(String ticketId) {
        return repository.findById(ticketId).map(HumanTicketPool::toDto);
    }

    /** 认领:WAITING → CLAIMED(兼容旧调用:owner 由调用方给出) */
    public Optional<HumanTask> claim(String ticketId, String owner) {
        return claim(ticketId, owner, null);
    }

    /** 认领:owner 来自安全主体,不信任请求体 */
    public Optional<HumanTask> claim(String ticketId, Principal principal) {
        String owner = principal == null || principal.isSystem()
                ? "anonymous"
                : (principal.displayName() == null || principal.displayName().isBlank()
                        ? principal.id() : principal.displayName());
        return claim(ticketId, owner, principal);
    }

    private Optional<HumanTask> claim(String ticketId, String owner, Principal principal) {
        return repository.findById(ticketId)
                .filter(e -> STATUS_WAITING.equals(e.getStatus()))
                .map(e -> {
                    e.setStatus(STATUS_CLAIMED);
                    e.setOwner(owner == null || owner.isBlank() ? "anonymous" : owner);
                    e.setUpdatedAt(Instant.now());
                    repository.save(e);
                    // 工单域:认领即指派处理人,列表/看板可直接看到当前处理人
                    ticketService.assign(ticketId, e.getOwner(), null);
                    if (principal == null) {
                        auditLogger.log(ticketId, "human-pool", "认领 owner=" + e.getOwner());
                    } else {
                        auditLogger.log(ticketId, "human-pool", "认领 owner=" + e.getOwner(), principal);
                    }
                    return toDto(e);
                });
    }

    /** 完结:CLAIMED → RESOLVED,工单状态转 CLOSED(兼容旧调用) */
    public Optional<HumanTask> resolve(String ticketId, String note) {
        return resolve(ticketId, note, null);
    }

    /** 完结:完结人来自安全主体,落 resolved_by 与审计 actor */
    public Optional<HumanTask> resolve(String ticketId, Principal principal, String note) {
        return resolve(ticketId, note, principal);
    }

    private Optional<HumanTask> resolve(String ticketId, String note, Principal principal) {
        return repository.findById(ticketId)
                .filter(e -> STATUS_CLAIMED.equals(e.getStatus()))
                .map(e -> {
                    e.setStatus(STATUS_RESOLVED);
                    e.setResolvedBy(principal == null ? null : principal.id());
                    e.setUpdatedAt(Instant.now());
                    repository.save(e);
                    // 人工结单解决码先落库,updateStatus 不会再用 AUTO 覆盖
                    ticketService.setResolutionCode(ticketId, "HUMAN_RESOLVED");
                    ticketService.updateStatus(ticketId, TicketService.STATUS_CLOSED);
                    // 客户线程缺最后一环时,人工完结后客户看到的仍是"已转人工"而不知处理结果;
                    // 这里补一条系统侧答复,线程闭环可回看(重复 resolve 已被状态过滤拦截,不会重复落消息)
                    String finalReply = note == null || note.isBlank()
                            ? "人工处理完成,工单已结单"
                            : "人工处理完成: " + note;
                    conversationService.appendAgent(ticketId, finalReply);
                    if (principal == null) {
                        auditLogger.log(ticketId, "human-pool", "完结 note=" + (note == null ? "" : note));
                    } else {
                        auditLogger.log(ticketId, "human-pool",
                                "完结 note=" + (note == null ? "" : note), principal);
                    }
                    afterHumanClosed(ticketId, finalReply);
                    // 人工结单同样触发客户结果通知(outbox 与状态同事务,外发提交后执行)
                    String tenantId = ticketService.get(ticketId)
                            .map(TicketService.Ticket::customerId).orElse(null);
                    events.publishEvent(new TicketOutcomeEvent(
                            ticketId, tenantId, TicketService.STATUS_CLOSED, finalReply));
                    return toDto(e);
                });
    }

    /**
     * 人工结单后的收尾旁路:与 AI 结单同口径调度质检、沉淀知识草稿。
     *
     * <p>失败只告警,不影响已经完成的人工结单;质检驳回会由事件监听器重新入池。
     */
    private void afterHumanClosed(String ticketId, String finalReply) {
        try {
            qualityReviewService.reviewAsync(ticketId, finalReply);
        } catch (Exception e) {
            auditLogger.log(ticketId, "quality-review", "调度失败: " + e.getMessage());
        }
        try {
            String title = ticketService.get(ticketId)
                    .map(TicketService.Ticket::title)
                    .filter(t -> t != null && !t.isBlank())
                    .orElse("工单 #" + ticketId + " 处理结论");
            String tenantId = ticketService.get(ticketId)
                    .map(TicketService.Ticket::customerId)
                    .orElse(null);
            knowledgeArticleService.createDraftFromTicket(ticketId, title, finalReply, tenantId);
        } catch (Exception e) {
            auditLogger.log(ticketId, "kb-draft", "人工结单沉淀失败: " + e.getMessage());
        }
    }

    private static HumanTask toDto(HumanTaskEntity e) {
        return new HumanTask(e.getTicketId(), e.getReason(), e.getDetail(), e.getStatus(),
                e.getOwner(), e.getResolvedBy(), e.getCreatedAt().toString(), e.getUpdatedAt().toString());
    }
}
