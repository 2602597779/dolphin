package com.dolphin.ticket.infra.audit;

import com.dolphin.cloud.CloudApiProperties;
import com.dolphin.compliance.PiiMasker;
import com.dolphin.identity.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 审计留痕:所有工单动作(查详情、查监控、执行写操作等)统一在此打结构化日志。
 * P0 起 log.info 同时落库(表 audit_log),重启后审计台账完好,支撑复盘与合规查询。
 *
 * <p>每条审计行必须携带 {@code provider}(当前生效的数据源 sim|http):数据源可插拔后,
 * 同一动作可能打向进程内模拟器或真实云 API——审计/复盘时如果分不清"这次重启是真是假",
 * HITL 场景下代价极高。provider 在启动装配期确定,运行期不变。
 */
@Component
public class AuditLogger {

    private static final Logger log = LoggerFactory.getLogger(AuditLogger.class);

    private final CloudApiProperties cloudProperties;
    private final AuditLogRepository auditLogRepository;

    public AuditLogger(CloudApiProperties cloudProperties, AuditLogRepository auditLogRepository) {
        this.cloudProperties = cloudProperties;
        this.auditLogRepository = auditLogRepository;
    }

    /**
     * 记录一次操作留痕。
     *
     * @param ticketId     工单号(告警链路为指纹)
     * @param action       动作名(如 queryTicketDetail / restartInstance)
     * @param paramsSummary 参数摘要(严禁包含密钥等敏感信息)
     */
    public void log(String ticketId, String action, String paramsSummary) {
        log(ticketId, action, paramsSummary, null);
    }

    /**
     * 记录一次带操作人的审计留痕。
     *
     * @param principal 操作人;null 表示系统内部动作(SYSTEM)
     */
    public void log(String ticketId, String action, String paramsSummary, Principal principal) {
        String actor = principal == null ? "system" : principal.id();
        String actorType = principal == null ? "SYSTEM" : principal.type().name();
        // 合规:审计会长期留存,落库/打印前统一掩码手机号/邮箱/身份证
        String masked = PiiMasker.mask(paramsSummary);
        log.info("[AUDIT] provider={} ticketId={} action={} actor={} params={}",
                cloudProperties.getProvider(), ticketId, action, actor, masked);
        auditLogRepository.save(new AuditLogEntity(ticketId, action, masked,
                actor, actorType, Instant.now()));
    }
}
