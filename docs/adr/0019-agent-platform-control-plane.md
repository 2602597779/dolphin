# ADR 0019：Agent 平台控制面（Agent/Tool Registry）

## 背景

A/B/C/D 让 Agent 能力越来越强，但 Agent 与工具仍是代码里的硬编码：换版本、停某个 Agent、禁用某工具都要改代码重发布。企业使用时需要“不发布就能治理”的控制面。

## 决策

新增 V23 `agent_definition` / `tool_definition` 两张台账，并提供 `/api/admin/platform/*` 管理接口。

- **Agent 台账**：名称、版本、阶段、负责人、启停；运行期只判断 `enabled`。
- **工具台账**：名称、READ/WRITE 风险、启停；运行期只判断 `enabled`。
- **只收紧不放宽**：工具仍受 `PlanningToolbox` 静态白名单约束；台账启用不能放开未注册工具。
- **缺行兜底**：台账没有记录时按启用处理，避免存量部署因数据缺失而瘫痪。
- **权限**：读走 `METRICS_READ`，写走新增 `PLATFORM_MANAGE`（仅 ADMIN），变更留审计。

## 后果

收益：

- Agent/工具启停与版本变成运行期治理动作，不需要重发布。
- 工具治理从“代码常量”升级为“台账 + 静态白名单”双重防御。

代价与边界：

- 台账是单实例数据库配置，多环境同步/灰度发布未实现。
- 还没有 Agent 评测中心、配额中心与在线调试台。
- 运行期判定当前只接入 planning/multi-agent 与规划工具，其他 Agent（triage/reply/quality）尚未接入开关。
