package com.dolphin.incident;

import com.dolphin.identity.Principal;
import com.dolphin.incident.repo.IncidentEntity;
import com.dolphin.incident.repo.IncidentRepository;
import com.dolphin.ticket.infra.audit.AuditLogger;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 事故服务:告警按 CI/规则聚合为事故,提供确认、解决与复盘摘要。
 *
 * <p>这是第二条 SRE 业务线,与工单域解耦:工单处理单次诉求,事故表达「一段时间内
 * 同一对象的告警簇」。两者通过 primary_ticket_id 关联,不强行合并生命周期。
 */
@Service
public class IncidentService {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_ACKNOWLEDGED = "ACKNOWLEDGED";
    public static final String STATUS_RESOLVED = "RESOLVED";

    public record IncidentView(String id, String tenantId, String title, String severity,
                               String status, String source, String ciRef, int alertCount,
                               String primaryTicketId, String summary, Instant startedAt,
                               Instant updatedAt, Instant resolvedAt) {
    }

    public record IngestResult(IncidentView incident, boolean created) {
    }

    private final IncidentRepository repository;
    private final AuditLogger auditLogger;
    private final Counter opened;
    private final Counter updated;
    private final Counter resolved;

    public IncidentService(IncidentRepository repository, AuditLogger auditLogger,
                           MeterRegistry meterRegistry) {
        this.repository = repository;
        this.auditLogger = auditLogger;
        this.opened = Counter.builder("dolphin.incidents").tag("action", "opened")
                .register(meterRegistry);
        this.updated = Counter.builder("dolphin.incidents").tag("action", "updated")
                .register(meterRegistry);
        this.resolved = Counter.builder("dolphin.incidents").tag("action", "resolved")
                .register(meterRegistry);
    }

    /** 告警聚合:同一 dedupeKey 的未解决事故合并,否则新建 */
    @Transactional
    public IngestResult ingest(String fingerprint, String alertName, String severity,
                               String summary, String ciRef, Instant startedAt) {
        String key = dedupeKey(alertName, ciRef);
        String mapped = mapSeverity(severity);
        Instant now = Instant.now();
        IncidentEntity active = repository
                .findFirstByDedupeKeyAndStatusNotOrderByStartedAtDesc(key, STATUS_RESOLVED)
                .orElse(null);
        if (active != null) {
            active.setAlertCount(active.getAlertCount() + 1);
            if (severityRank(mapped) < severityRank(active.getSeverity())) {
                active.setSeverity(mapped);
            }
            active.setUpdatedAt(now);
            repository.save(active);
            updated.increment();
            auditLogger.log(active.getId(), "incident:updated",
                    "key=" + key + " alerts=" + active.getAlertCount());
            return new IngestResult(toView(active), false);
        }
        IncidentEntity entity = new IncidentEntity(UUID.randomUUID().toString(), null, key,
                titleOf(alertName, ciRef), mapped, STATUS_OPEN, "ALERT", blankToNull(ciRef), 1,
                startedAt == null ? now : startedAt);
        repository.save(entity);
        opened.increment();
        auditLogger.log(entity.getId(), "incident:opened",
                "key=" + key + " severity=" + mapped + " fingerprint=" + fingerprint);
        return new IngestResult(toView(entity), true);
    }

    @Transactional
    public IncidentView acknowledge(String id, Principal principal) {
        IncidentEntity entity = require(id);
        if (STATUS_RESOLVED.equals(entity.getStatus())) {
            throw new IllegalStateException("事故已解决,不能再确认: " + id);
        }
        entity.setStatus(STATUS_ACKNOWLEDGED);
        entity.setUpdatedAt(Instant.now());
        repository.save(entity);
        auditLogger.log(id, "incident:acknowledge", "status=ACKNOWLEDGED", principal);
        return toView(entity);
    }

    @Transactional
    public IncidentView resolve(String id, String summary, Principal principal) {
        IncidentEntity entity = require(id);
        if (STATUS_RESOLVED.equals(entity.getStatus())) {
            throw new IllegalStateException("事故已解决: " + id);
        }
        entity.setStatus(STATUS_RESOLVED);
        entity.setSummary(summary == null ? null : truncate(summary));
        entity.setResolvedAt(Instant.now());
        entity.setUpdatedAt(entity.getResolvedAt());
        repository.save(entity);
        resolved.increment();
        auditLogger.log(id, "incident:resolve", "summary=" + summary, principal);
        return toView(entity);
    }

    public List<IncidentView> recent(String status, String tenantId, int limit) {
        int size = Math.max(1, Math.min(limit, 100));
        List<IncidentEntity> entities;
        if (status == null || status.isBlank()) {
            entities = repository.findAllByOrderByStartedAtDesc(PageRequest.of(0, size));
        } else {
            entities = repository.findByStatusOrderByStartedAtDesc(status, PageRequest.of(0, size));
        }
        return entities.stream()
                .filter(e -> tenantId == null || tenantId.isBlank()
                        || tenantId.equals(e.getTenantId()))
                .map(IncidentService::toView).toList();
    }

    public IncidentView get(String id) {
        return toView(require(id));
    }

    private IncidentEntity require(String id) {
        return repository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("事故不存在: " + id));
    }

    static String dedupeKey(String alertName, String ciRef) {
        return ciRef != null && !ciRef.isBlank() ? "ci:" + ciRef.trim()
                : "alert:" + (alertName == null ? "" : alertName.trim());
    }

    static String mapSeverity(String severity) {
        if (severity == null) {
            return "P2";
        }
        return switch (severity.trim().toLowerCase()) {
            case "critical", "p1", "fatal" -> "P1";
            case "info", "p3", "low" -> "P3";
            default -> "P2";
        };
    }

    /** P1 更严重,数值越小越严重 */
    static int severityRank(String severity) {
        return switch (severity) {
            case "P1" -> 1;
            case "P2" -> 2;
            default -> 3;
        };
    }

    private static String titleOf(String alertName, String ciRef) {
        String name = alertName == null || alertName.isBlank() ? "未命名告警" : alertName.trim();
        return ciRef == null || ciRef.isBlank() ? name : name + " @ " + ciRef.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value) {
        return value.length() <= 4000 ? value : value.substring(0, 4000);
    }

    private static IncidentView toView(IncidentEntity e) {
        return new IncidentView(e.getId(), e.getTenantId(), e.getTitle(), e.getSeverity(),
                e.getStatus(), e.getSource(), e.getCiRef(), e.getAlertCount(),
                e.getPrimaryTicketId(), e.getSummary(), e.getStartedAt(), e.getUpdatedAt(),
                e.getResolvedAt());
    }
}
