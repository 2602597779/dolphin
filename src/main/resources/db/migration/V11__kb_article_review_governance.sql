-- 知识时效治理:发布时设置复审到期时间;到期/超时提醒后记录提醒时间,避免巡检重复轰炸。
ALTER TABLE kb_article ADD COLUMN next_review_at TIMESTAMP(6) WITH TIME ZONE;
ALTER TABLE kb_article ADD COLUMN review_reminded_at TIMESTAMP(6) WITH TIME ZONE;
