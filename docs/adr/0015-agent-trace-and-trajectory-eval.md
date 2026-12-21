# ADR 0015：Agent 轨迹与轨迹级评测

- 状态：Accepted
- 日期：2026-12-21

## 背景

Agent 的诊断行为是黑盒：审计只记录节点进出，看不到模型调用了哪些工具、看到了什么、为什么改结论。没有轨迹就无法做：
- 失败归因（模型错/工具错/证据不足/策略拦截）
- 轨迹级离线回归
- 单次任务 token/成本归因
- 后续规划、多 Agent、长期记忆的度量

## 决策

1. 新增 `agent_run` / `agent_step` 两级轨迹，存脱敏摘要与 SHA-256，不存完整敏感输入。
2. `AgentRunContext` 提供线程级上下文；`AgentTraceRecorder` 用 `REQUIRES_NEW` 行级事务，失败 fail-soft。
3. 工具埋点用 Spring AI `ToolCallback` 装饰器 `TracedToolCallback`，工具实现零改动。
4. 模型 usage 通过 `LlmUsageContext` 线程级监听归因到 run 与最近一步。
5. 新增 `AgentTraceController`：工单维度按工单数据范围鉴权，运营维度需 `METRICS_READ`。
6. 新增 `AgentTrajectoryEvalTest`，用 scripted tool calls 断言必调工具、最大步数、禁用工具与异常收敛。

## 后果

正向：
- 诊断链路可回放、可评测、可按单归因成本。
- 后续规划循环/多 Agent/记忆可直接复用同一套 trace 与评测骨架。
- 轨迹落库失败不影响工单主流程。

代价与边界：
- 摘要仍是脱敏后的截断文本，不是完整证据；完整输入需从工具日志回查。
- 当前工具级埋点只覆盖诊断；其他 Agent 只有 run 级。
- 未实现轨迹保留期清理；长期运行需补 retention job。
- 评测模型是脚本化工具调用，不是真实模型轨迹；真实模型回归仍需 live 数据。
