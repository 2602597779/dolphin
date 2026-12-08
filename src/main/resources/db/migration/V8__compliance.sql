-- 合规:审计保留策略按 at 清理,补时间索引避免全表扫描。
CREATE INDEX idx_audit_log_at ON audit_log (at);
