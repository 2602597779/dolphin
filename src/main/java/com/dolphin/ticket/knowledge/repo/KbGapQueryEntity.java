package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 知识缺口查询留痕(表 kb_gap_query):只记录无召回/低置信,供运营聚合分析。 */
@Entity
@Table(name = "kb_gap_query")
public class KbGapQueryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "query_text", nullable = false, length = 512)
    private String queryText;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "outcome", nullable = false, length = 24)
    private String outcome;

    @Column(name = "source", length = 32)
    private String source;

    @Column(name = "candidate_count", nullable = false)
    private int candidateCount;

    @Column(name = "top_score")
    private Double topScore;

    @Column(name = "quality_reason", length = 128)
    private String qualityReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KbGapQueryEntity() {
    }

    public KbGapQueryEntity(String queryText, String tenantId, String outcome, String source,
                            int candidateCount, Double topScore, String qualityReason, Instant now) {
        this.queryText = queryText;
        this.tenantId = tenantId;
        this.outcome = outcome;
        this.source = source;
        this.candidateCount = candidateCount;
        this.topScore = topScore;
        this.qualityReason = qualityReason;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getQueryText() {
        return queryText;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getSource() {
        return source;
    }

    public int getCandidateCount() {
        return candidateCount;
    }

    public Double getTopScore() {
        return topScore;
    }

    public String getQualityReason() {
        return qualityReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
