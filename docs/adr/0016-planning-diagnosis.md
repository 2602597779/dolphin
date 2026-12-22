# ADR 0016：规划式诊断（Plan → Act → Observe → Replan → Synthesize）

- 状态：Accepted
- 日期：2026-12-22

## 背景

原 `DiagnosisAgent` 是单轮模型调用，虽然挂了只读工具，但没有显式计划、证据链、重规划和预算控制。轨迹（ADR 0015）能记录行为，但无法证明 Agent 会“调查”。

## 决策

1. 新增 `PlanningDiagnosisAgent`，用确定性 Java 循环控制：
   - `Plan`：模型输出 JSON（假设/步骤/停止条件）
   - `Act`：只执行白名单只读工具
   - `Observe`：模型输出证据是否充分/是否重规划
   - `Replan`：最多 2 次
   - `Synthesize`：复用 `DiagnosisAgent` 的 PROPOSAL 契约解析
2. `PlanningModel` 作为模型边界：生产 `ChatPlanningModel` 走 ChatClient，测试注入脚本实现。
3. 预算：步数 5、重规划 2、token 6000、时长 20s；耗尽/非法计划/工具异常/无证据 fail-closed 转人工。
4. 工具白名单：`getInstanceStatus/getMetrics/getLogs/getActiveAlerts/searchSimilarTickets`；新增后两个只读工具（sim 默认实现）。
5. Feature flag `dolphin.agent.planning.enabled=false`，关闭时完全回退 legacy，避免一次性替换。
6. 轨迹复用 V20：记录 `PLAN/ACT/TOOL/OBSERVE/REPLAN/SYNTHESIZE` 与 `stopReason`。

## 后果

正向：
- Agent 从“单轮生成”升级为“假设-取证-重规划”，可解释性与诊断质量上限提高。
- 预算与 fail-closed 让成本/风险可控；写操作边界不变。
- 轨迹可直接展示调查过程，支撑面试/复盘/评测。

代价与边界：
- 单次诊断可能多几次模型调用，延迟/token 上升；默认关闭，由部署方按场景开启。
- 计划 JSON 契约可能不稳定；非法计划直接转人工，不自动猜测。
- 工具面 7 个只读工具；拓扑为模拟数据，变更记录为真实台账摘要，均不含敏感细节。
- 为避免 ticket → change 反向依赖成环，近期变更通过消费方定义的 `RecentChangeQuery` 端口访问，`ChangeService` 实现该端口。
- 已有 `PlanningVsLegacyEvalTest` 脚本桩对照评测（证据覆盖、工具数、根因收敛、重规划、安全拦截）；真实模型推理质量仍需 live 对照。
