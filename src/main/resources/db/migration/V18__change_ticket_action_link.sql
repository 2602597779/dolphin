-- 变更单接入工单执行链:记录变更的来源动作与目标,支撑「同一工单同一动作只开一张活跃变更」的幂等。
-- source_action/source_target 为空 = 人工独立创建的变更(保持 V17 语义)。
ALTER TABLE change_request ADD COLUMN source_action VARCHAR(64);
ALTER TABLE change_request ADD COLUMN source_target VARCHAR(256);

CREATE INDEX idx_change_request_source
    ON change_request (ticket_id, source_action, source_target, status);
