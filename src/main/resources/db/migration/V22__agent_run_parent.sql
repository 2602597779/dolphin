-- C.2: 多 Agent 协作的父子轨迹。子 run 指向发起它的协作 run。
ALTER TABLE agent_run ADD COLUMN parent_run_id VARCHAR(64);

CREATE INDEX idx_agent_run_parent ON agent_run (parent_run_id);
