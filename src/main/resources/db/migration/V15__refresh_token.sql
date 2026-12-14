-- RBAC Phase 2:刷新令牌(不透明随机串只存 SHA-256,不存明文)。
-- 支持绝对过期、空闲超时、轮换撤销与"记住我";登出/禁用时按 user_id 批量撤销。
CREATE TABLE refresh_token (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    token_hash VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    idle_timeout_seconds BIGINT NOT NULL,
    last_used_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    remember_me BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at TIMESTAMP(6) WITH TIME ZONE,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX uk_refresh_token_hash ON refresh_token (token_hash);
CREATE INDEX idx_refresh_token_user ON refresh_token (user_id, revoked_at);
