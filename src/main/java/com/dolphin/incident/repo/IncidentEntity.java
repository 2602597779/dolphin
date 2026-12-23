package com.dolphin.incident.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 事故台账(表 incident):告警按 CI/规则聚合后的处置单元。 */
@Entity
@Table(name = "incident")
public class IncidentEntity {

    @Id
    @Column(name = "id", length = 64)
    private String id;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "dedupe_key", nullable = false, length = 256)
    private String dedupeKey;

    @Column(name = "title", nullable = false, length = 512)
    private String title;

    @Column(name = "severity", nullable = false, length = 8)
    private String severity;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "source", nullable = false, length = 32)
    private String source;

    @Column(name = "ci_ref", length = 128)
    private String ciRef;

    @Column(name = "alert_count", nullable = false)
    private int alertCount;

    @Column(name = "primary_ticket_id", length = 64)
    private String primaryTicketId;

    @Column(name = "summary", length = 4096)
    private String summary;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected IncidentEntity() {
    }

    public IncidentEntity(String id, String tenantId, String dedupeKey, String title,
                          String severity, String status, String source, String ciRef,
                          int alertCount, Instant startedAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.dedupeKey = dedupeKey;
        this.title = title;
        this.severity = severity;
        this.status = status;
        this.source = source;
        this.ciRef = ciRef;
        this.alertCount = alertCount;
        this.startedAt = startedAt;
        this.updatedAt = startedAt;
    }

    public String getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getDedupeKey() {
        return dedupeKey;
    }

    public String getTitle() {
        return title;
    }

    public String getSeverity() {
        return severity;
    }

    public String getStatus() {
        return status;
    }

    public String getSource() {
        return source;
    }

    public String getCiRef() {
        return ciRef;
    }

    public int getAlertCount() {
        return alertCount;
    }

    public String getPrimaryTicketId() {
        return primaryTicketId;
    }

    public String getSummary() {
        return summary;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void setAlertCount(int alertCount) {
        this.alertCount = alertCount;
    }

    public void setPrimaryTicketId(String primaryTicketId) {
        this.primaryTicketId = primaryTicketId;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }
}
