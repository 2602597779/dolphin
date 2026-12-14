# ADR-0007：业务指标用定时快照

## 状态
已采纳

## 背景
Prometheus 每次抓取都会调用 Gauge 取值函数。若在 Gauge 内直接做聚合查询，抓取频率会放大数据库压力。

## 决策
- `BusinessMetricsBinder` 用 `@Scheduled` 定时调用 `MetricsService.summary()`，结果缓存到 `AtomicReference`。
- Gauge 只读内存快照；刷新失败保留上次值并记 WARN，不让指标线程崩溃。
- 暴露 8 个业务 Gauge：工单总数、自动化率、升级率、审批率、质检通过率、MTTR、SLA 合规率、CSAT。

## 后果
- 优点：抓取零 DB 压力；指标口径与报表 `MetricsService` 完全一致。
- 代价：指标有最长一个刷新周期的滞后；默认 60s，可配置。
