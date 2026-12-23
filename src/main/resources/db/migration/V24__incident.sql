-- B: 第二条 SRE 业务线「告警 → 事故」。告警按 CI/规则聚合成事故,支持确认/解决与复盘摘要。
CREATE TABLE incident (
    id               VARCHAR(64)  PRIMARY KEY,
    tenant_id        VARCHAR(64),
    dedupe_key       VARCHAR(256) NOT NULL,
    title            VARCHAR(512) NOT NULL,
    severity         VARCHAR(8)   NOT NULL,
    status           VARCHAR(32)  NOT NULL,
    source           VARCHAR(32)  NOT NULL,
    ci_ref           VARCHAR(128),
    alert_count      INT          NOT NULL,
    primary_ticket_id VARCHAR(64),
    summary          VARCHAR(4096),
    started_at       TIMESTAMP    NOT NULL,
    updated_at       TIMESTAMP    NOT NULL,
    resolved_at      TIMESTAMP
);

CREATE INDEX idx_incident_tenant_status ON incident (tenant_id, status);
CREATE INDEX idx_incident_dedupe ON incident (dedupe_key, status);
