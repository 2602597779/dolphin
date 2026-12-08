package com.dolphin.sla;

import com.dolphin.cluster.SlaBreachGuard;
import com.dolphin.notify.NotifySender;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.repo.TicketEntity;
import com.dolphin.ticket.repo.TicketRepository;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * SLA 超时巡检(阶段3):周期扫描未闭环工单,超时自动升级人工兜底。
 *
 * <p>规则(与 {@link SlaProperties} 语义一致):
 * <ul>
 *   <li><b>响应超时</b>:卡在 NEW/RUNNING(图尚未产出客户可见回复)超过响应时限;</li>
 *   <li><b>解决超时</b>:未 CLOSED(含 PENDING_APPROVAL/ESCALATED)超过解决时限。</li>
 * </ul>
 *
 * <p>超时动作(一次性,幂等):抢占超时处置权并落 {@code ticket.sla_breach_at} 留痕 → 未在人工池则入队 →
 * 审计 {@code sla-breach} → 钉钉加急(webhook 未配置自动降级审计日志,不中断流程)。
 * 已留痕的工单后续扫描直接跳过,避免重复入队/重复加急刷屏。
 *
 * <p>多实例口径(P0):幂等不再依赖"进程内读-改-写",而是由
 * {@link SlaBreachGuard} 做原子抢占(默认条件 UPDATE),多节点同时巡检同一张超时单
 * 也只有抢占成功的那一个节点执行入池/审计/通知。
 *
 * <p>实现细节:不改写工单状态——审批中断的单仍可正常 approve 续跑结单,
 * SLA 升级是"拉人兜底"而非"改判流程",人工池完结(resolve)会把工单转 CLOSED。
 */
@Component
public class SlaMonitor {

    private static final Logger log = LoggerFactory.getLogger(SlaMonitor.class);

    private final TicketRepository ticketRepository;
    private final HumanTicketPool humanTicketPool;
    private final AuditLogger auditLogger;
    private final NotifySender notifySender;
    private final SlaPolicyService policyService;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    /**
     * 超时处置权守卫(P0 多实例就绪:从"读-改-写"改为原子抢占)。
     * 默认 {@link com.dolphin.cluster.DbSlaBreachGuard}(条件 UPDATE),
     * 多实例下同一张超时单只会有一个节点抢占成功。
     */
    private final SlaBreachGuard breachGuard;

    public SlaMonitor(TicketRepository ticketRepository,
                      HumanTicketPool humanTicketPool,
                      AuditLogger auditLogger,
                      NotifySender notifySender,
                      SlaPolicyService policyService,
                      SlaBreachGuard breachGuard,
                      MeterRegistry meterRegistry,
                      Clock clock) {
        this.ticketRepository = ticketRepository;
        this.humanTicketPool = humanTicketPool;
        this.auditLogger = auditLogger;
        this.notifySender = notifySender;
        this.policyService = policyService;
        this.breachGuard = breachGuard;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    /**
     * 周期巡检。扫描周期由 {@code dolphin.sla.scan-interval} 控制(默认 60s,
     * 演示/测试可配 10s);方法本身幂等,直接调用即可在单测中驱动。
     */
    @Scheduled(fixedDelayString = "${dolphin.sla.scan-interval:60s}",
            initialDelayString = "${dolphin.sla.scan-initial-delay:30s}")
    public void scan() {
        Instant now = clock.instant();
        // 一轮扫描共用一份策略快照:扫描途中改配置不会让同批工单口径不一致
        SlaPolicyService.PolicySet policies = policyService.load();
        // 未闭环且从未 breach 的工单(breach 留痕后跳过,天然幂等)
        List<TicketEntity> openTickets =
                ticketRepository.findByStatusNotAndSlaBreachAtIsNull(TicketService.STATUS_CLOSED);
        for (TicketEntity ticket : openTickets) {
            String priority = priorityOrDefault(ticket.getPriority());
            Duration age = effectiveAge(ticket, now);
            String level = breachLevel(ticket.getStatus(), priority, age, policies, ticket.getCustomerId());
            if (level != null) {
                breach(ticket, priority, age, level, now, policies);
            }
        }
    }

    /**
     * 有效计时 = 墙钟时长 - 累计暂停秒数 - 当前暂停段的已暂停时长。
     * 暂停期间不产生新的超时;暂停前已超时的单仍会按超时处置(不因暂停洗白)。
     */
    private static Duration effectiveAge(TicketEntity ticket, Instant now) {
        Duration wall = Duration.between(ticket.getCreatedAt(), now);
        long paused = ticket.getSlaPausedSeconds() == null ? 0 : ticket.getSlaPausedSeconds();
        if (ticket.getSlaPausedAt() != null) {
            paused += Math.max(0, Duration.between(ticket.getSlaPausedAt(), now).getSeconds());
        }
        Duration age = wall.minusSeconds(paused);
        return age.isNegative() ? Duration.ZERO : age;
    }

    /** 判定超时级别:null=未超时;RESPONSE=响应超时;RESOLVE=解决超时(响应未超先判响应) */
    private String breachLevel(String status, String priority, Duration age,
                               SlaPolicyService.PolicySet policies, String tenantId) {
        SlaPolicyService.Limits limits = policies.limits(tenantId, priority);
        // NEW/RUNNING/PROCESSING 均视为"尚未产出客户可见回复":PROCESSING 是 O8 异步受理后的在途状态,
        // 图卡死(线程丢失/云调用悬挂)时由响应计时器兜底升级人工,工单不会停在 PROCESSING 无人问津
        if ((TicketService.STATUS_NEW.equals(status) || TicketService.STATUS_RUNNING.equals(status)
                || TicketService.STATUS_PROCESSING.equals(status))
                && age.compareTo(limits.response()) > 0) {
            return "RESPONSE";
        }
        if (age.compareTo(limits.resolve()) > 0) {
            return "RESOLVE";
        }
        return null;
    }

    /** 超时动作:抢占处置权(留痕) + 入队(若未在池) + 审计 + 加急通知 */
    private void breach(TicketEntity ticket, String priority, Duration age, String level, Instant now,
                        SlaPolicyService.PolicySet policies) {
        String ticketId = ticket.getId();
        // 多实例防重:抢占 + 留痕是同一个原子动作(条件 UPDATE where sla_breach_at is null)。
        // 抢不到说明别的节点(或上一轮巡检)已经处置过这张单,直接跳过全部副作用:
        // 不重复入人工池、不重复审计、不重复加急——这正是单实例靠"内存幂等"做不到的地方。
        if (!breachGuard.claim(ticketId, now)) {
            log.debug("[sla] 超时处置权已被抢占,跳过 ticketId={} level={}", ticketId, level);
            return;
        }
        // 业务指标:Prometheus 侧按 level/priority 聚合,告警规则见 deploy/prometheus/alert-rules.yml
        Counter.builder("dolphin.sla.breach")
                .description("SLA 超时并成功升级的工单数")
                .tag("level", level)
                .tag("priority", priority)
                .register(meterRegistry)
                .increment();

        SlaPolicyService.Limits limits = policies.limits(ticket.getCustomerId(), priority);
        String reason = "SLA超时:" + level + "(优先级" + priority + ",已耗时" + minutes(age)
                + "分钟,时限" + minutes(limitOf(level, limits)) + "分钟)";
        // 未入人工池才入队:保留已认领(CLAIMED)状态,不重置别人的处理进度
        boolean newlyQueued = humanTicketPool.get(ticketId).isEmpty();
        if (newlyQueued) {
            humanTicketPool.add(ticketId, reason, "原始诉求:" + ticket.getRawMessage());
        }
        auditLogger.log(ticketId, "sla-breach", reason + (newlyQueued ? " 已升级人工池" : " 已在人工池,仅加急"));

        // 加急通知:走通知通道(direct=同步直发 | mq=进程内缓冲+限速+重试);
        // 未配置 webhook 时下游自身降级为日志,不中断 SLA 处置
        String text = "### [SLA加急] " + reason + "\n\n- 工单号:" + ticketId + "\n- 优先级:"
                + priority + "\n- 状态:" + ticket.getStatus() + "\n- 原始诉求:"
                + abbreviate(ticket.getRawMessage(), 60) + "\n\n请尽快认领处理(POST /api/human-tickets/"
                + ticketId + "/claim)。";
        boolean notified = notifySender.send("[SLA加急] 工单 " + ticketId, text);
        log.warn("[sla] {} ticketId={} priority={} age={}m notified={}",
                reason, ticketId, priority, minutes(age), notified);
    }

    private static Duration limitOf(String level, SlaPolicyService.Limits limits) {
        return "RESPONSE".equals(level) ? limits.response() : limits.resolve();
    }

    private static String priorityOrDefault(String priority) {
        return priority == null || priority.isBlank() ? SlaPriorityRules.P3 : priority;
    }

    private static long minutes(Duration d) {
        return Math.max(0, d.truncatedTo(ChronoUnit.SECONDS).toSeconds() / 60);
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
