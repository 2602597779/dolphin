-- RBAC Phase 2:运营登录密码哈希。
-- 与 api_key_hash 分离:X-Operator-Key 继续走 SHA-256 兼容路径,登录密码升级为 PBKDF2。
-- 历史行为 NULL:首次成功登录后由应用透明升级,不做一次性数据迁移。
ALTER TABLE app_user ADD COLUMN password_hash VARCHAR(160);
