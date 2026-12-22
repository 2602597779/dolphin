-- D: 长期情景记忆。每个已结单工单沉淀一条「症状 → 处置」情景,供后续相似事故召回。
CREATE TABLE incident_episode (
    id            VARCHAR(64)  PRIMARY KEY,
    tenant_id     VARCHAR(64),
    ticket_id     VARCHAR(64)  NOT NULL,
    ci_ref        VARCHAR(128),
    symptom       VARCHAR(2048) NOT NULL,
    root_cause    VARCHAR(2048),
    resolution    VARCHAR(4096),
    outcome       VARCHAR(32)  NOT NULL,
    quality_score DOUBLE       NOT NULL DEFAULT 0.5,
    created_at    TIMESTAMP    NOT NULL
);

CREATE INDEX idx_incident_tenant_created ON incident_episode (tenant_id, created_at);
CREATE INDEX idx_incident_ticket ON incident_episode (ticket_id);
