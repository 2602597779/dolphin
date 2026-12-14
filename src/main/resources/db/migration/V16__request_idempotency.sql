-- 提交幂等:同一凭证(scope)下同一 requestId 只受理一次,重复提交返回首次工单号。
-- 主键 (scope, idem_key) 既是对外幂等键,也是并发兜底:多实例同时提交时
-- 由数据库唯一约束保证只有一行胜出,应用层读回首次工单号,不重复跑图。
CREATE TABLE request_idempotency (
    scope      VARCHAR(128) NOT NULL,
    idem_key   VARCHAR(128) NOT NULL,
    ticket_id  VARCHAR(64)  NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_request_idempotency PRIMARY KEY (scope, idem_key)
);

-- 按工单回查(演示/排查:确认某个提交是否命中幂等)
CREATE INDEX ix_request_idempotency_ticket ON request_idempotency (ticket_id);
