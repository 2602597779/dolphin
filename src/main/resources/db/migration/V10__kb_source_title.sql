-- 来源标题:上传/URL/粘贴入口解析出的标题随来源落库,摄取完成后作为草稿标题,
-- 避免统一从正文首行截断(URL 页面标题与正文首个 h1 可能不同)。
ALTER TABLE kb_source_document ADD COLUMN title VARCHAR(512);
