package com.dolphin.ticket.memory.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 已结单故障的情景记忆(表 incident_episode)。 */
@Entity
@Table(name = "incident_episode")
public class IncidentEpisodeEntity {

    @Id
    @Column(name = "id", length = 64)
    private String id;

    /** 租户隔离键(客户 ID);null = 内部渠道 */
    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "ticket_id", nullable = false, length = 64)
    private String ticketId;

    @Column(name = "ci_ref", length = 128)
    private String ciRef;

    @Column(name = "symptom", nullable = false, length = 2048)
    private String symptom;

    @Column(name = "root_cause", length = 2048)
    private String rootCause;

    @Column(name = "resolution", length = 4096)
    private String resolution;

    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;

    @Column(name = "quality_score", nullable = false)
    private double qualityScore;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected IncidentEpisodeEntity() {
    }

    public IncidentEpisodeEntity(String id, String tenantId, String ticketId, String ciRef,
                                 String symptom, String rootCause, String resolution,
                                 String outcome, double qualityScore, Instant createdAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.ticketId = ticketId;
        this.ciRef = ciRef;
        this.symptom = symptom;
        this.rootCause = rootCause;
        this.resolution = resolution;
        this.outcome = outcome;
        this.qualityScore = qualityScore;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getTicketId() {
        return ticketId;
    }

    public String getCiRef() {
        return ciRef;
    }

    public String getSymptom() {
        return symptom;
    }

    public String getRootCause() {
        return rootCause;
    }

    public String getResolution() {
        return resolution;
    }

    public String getOutcome() {
        return outcome;
    }

    public double getQualityScore() {
        return qualityScore;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
