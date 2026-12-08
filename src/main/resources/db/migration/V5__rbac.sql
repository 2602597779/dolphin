-- D6/RBAC:运营人员身份与角色 + 审计 actor + 人工任务完结人 + 审批角色快照
-- 设计口径:客户仍走 X-API-Key(租户身份);运营人员走 X-Operator-Key(app_user)。
-- 角色固定枚举:VIEWER/AGENT/APPROVER/ADMIN,权限矩阵在 PermissionMatrix 集中维护。

CREATE TABLE support_team (
    id         VARCHAR(64)  NOT NULL,
    name       VARCHAR(128) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_support_team PRIMARY KEY (id)
);

INSERT INTO support_team (id, name, created_at)
VALUES ('team-ops', '运营支持组', CURRENT_TIMESTAMP);

CREATE TABLE app_user (
    id           VARCHAR(64)  NOT NULL,
    username     VARCHAR(64)  NOT NULL,
    display_name VARCHAR(128) NOT NULL,
    api_key_hash VARCHAR(128) NOT NULL,
    role_name    VARCHAR(32)  NOT NULL,
    team_id      VARCHAR(64),
    enabled      BOOLEAN      NOT NULL,
    created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_app_user PRIMARY KEY (id),
    CONSTRAINT uk_app_user_username UNIQUE (username),
    CONSTRAINT uk_app_user_api_key_hash UNIQUE (api_key_hash)
);

-- 审计 actor:存量行按 SYSTEM 兜底,新行由 AuditLogger 写入
ALTER TABLE audit_log ADD COLUMN actor VARCHAR(64) DEFAULT 'system';
ALTER TABLE audit_log ADD COLUMN actor_type VARCHAR(16) DEFAULT 'SYSTEM';

-- 人工任务完结人(owner 表示认领人)
ALTER TABLE human_task ADD COLUMN resolved_by VARCHAR(64);

-- 审批决策角色快照(客户自审批为 CUSTOMER,运营审批为 APPROVER/ADMIN)
ALTER TABLE approval_decision ADD COLUMN approver_role VARCHAR(32);
