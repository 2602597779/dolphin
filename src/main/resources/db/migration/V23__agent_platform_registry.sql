-- E: Agent 平台控制面。Agent 与工具定义进入台账,支持运行期启停而无需改代码/重发布。
CREATE TABLE agent_definition (
    name        VARCHAR(64)  PRIMARY KEY,
    version     VARCHAR(32)  NOT NULL,
    stage       VARCHAR(32)  NOT NULL,
    description VARCHAR(512),
    enabled     BOOLEAN      NOT NULL,
    owner       VARCHAR(64),
    updated_at  TIMESTAMP    NOT NULL
);

CREATE TABLE tool_definition (
    name        VARCHAR(64)  PRIMARY KEY,
    risk_level  VARCHAR(16)  NOT NULL,
    description VARCHAR(512),
    enabled     BOOLEAN      NOT NULL,
    updated_at  TIMESTAMP    NOT NULL
);

INSERT INTO agent_definition (name, version, stage, description, enabled, owner, updated_at) VALUES
 ('triage', 'v1', 'TRIAGE', '分诊与优先级判定', TRUE, 'team-ops', CURRENT_TIMESTAMP),
 ('diagnosis', 'v1', 'DIAGNOSIS', '单轮诊断(legacy)', TRUE, 'team-ops', CURRENT_TIMESTAMP),
 ('planning-diagnosis', 'v1', 'DIAGNOSIS', '规划式诊断(Plan/Act/Observe/Replan/Synthesize)', TRUE, 'team-ops', CURRENT_TIMESTAMP),
 ('multi-agent', 'v1', 'DIAGNOSIS', '多 Agent 协作(调查/评审/处置/校验)', TRUE, 'team-ops', CURRENT_TIMESTAMP),
 ('kb-answer', 'v1', 'KNOWLEDGE', '知识问答', TRUE, 'team-kb', CURRENT_TIMESTAMP),
 ('reply', 'v1', 'REPLY', '回复润色', TRUE, 'team-ops', CURRENT_TIMESTAMP),
 ('quality', 'v1', 'QUALITY', '质检', TRUE, 'team-qa', CURRENT_TIMESTAMP);

INSERT INTO tool_definition (name, risk_level, description, enabled, updated_at) VALUES
 ('getInstanceStatus', 'READ', '实例状态', TRUE, CURRENT_TIMESTAMP),
 ('getMetrics', 'READ', '监控指标', TRUE, CURRENT_TIMESTAMP),
 ('getLogs', 'READ', '实例日志', TRUE, CURRENT_TIMESTAMP),
 ('getActiveAlerts', 'READ', '活跃告警', TRUE, CURRENT_TIMESTAMP),
 ('searchSimilarTickets', 'READ', '相似工单', TRUE, CURRENT_TIMESTAMP),
 ('getServiceTopology', 'READ', '服务拓扑', TRUE, CURRENT_TIMESTAMP),
 ('getRecentChanges', 'READ', '近期变更', TRUE, CURRENT_TIMESTAMP),
 ('searchSimilarIncidents', 'READ', '历史情景记忆', TRUE, CURRENT_TIMESTAMP);
