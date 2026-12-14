# ADR-0006：Flyway 版本化 + 存量基线

## 状态
已采纳

## 背景
早期用 `ddl-auto: update`，schema 变更不可审计、漂移不可控。已有本地 `./data/dolphin` H2 文件库没有迁移历史。

## 决策
- 默认 `ddl-auto: validate`，schema 只由 `db/migration` 的 `V*__*.sql` 管理。
- `baseline-on-migrate=true`、`baseline-version=1`：存量库首次启动视同已到 V1，此后只走 V2+；全新库正常执行 V1。
- 迁移只做**增量**（加列/加表/加索引），保持旧数据与旧构造器可用。

## 后果
- 优点：schema 可审计，漂移启动即失败；离线测试用内存库自动跑全量迁移。
- 代价：MySQL profile 暂时关闭 Flyway 并用 `ddl-auto: update`（V1 为 H2 方言），真上 MySQL 需另立 vendor 迁移系列。
