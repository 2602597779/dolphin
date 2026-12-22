# ADR 0017：多 Agent 协作最小闭环（C）

## 背景

单 Agent 规划已经能完成「计划→取证→结论」，但真实故障处理还需要角色分工与交接：谁调查、谁评审、谁决定转人工。直接上多模型自由对话会带来不可控的 token、循环与越权风险。

## 决策

先实现确定性的最小协作闭环，默认关闭：

```text
COMMANDER 派发 → INVESTIGATOR 调查 → REVIEWER 规则评审 → COMMANDER 裁决
```

- **调查角色复用**：`Investigator` 是函数接口，由既有 `DiagnosisAgent` 或 `PlanningDiagnosisAgent` 注入；不新增一套推理实现。
- **评审不调模型**：`ProposalReviewer` 只检查契约合法性、报告是否为空、动作建议置信度是否低于阈值；规则可测、可解释、成本为零。
- **共享看板**：`AgentBoard` 记录角色产出与 handoff；同时写 V20 轨迹（`DISPATCH/HANDOFF/REVIEW/DECISION`）与 `agent-handoff` 审计事件。
- **fail-closed**：调查异常或评审拒绝一律 `proposalInvalid=true`，沿既有路由转人工；不新增写操作面。
- **开关独立**：`dolphin.agent.multi-agent.enabled=false`，与 planning 开关正交；关闭时行为与之前完全一致。

## 后果

收益：

- 把「分工、交接、评审」变成可回放、可测试的确定性流程，而不是提示词里的角色扮演。
- 评审层为后续 Remediator/Verifier 与风险策略留出扩展点。
- 默认关闭，成本与行为风险可控。

代价与边界：

- 当前只有诊断阶段协作，没有真正的多模型并发/协商。
- 子 Agent 的 run 之间没有父子关联，轨迹需要按 ticket 聚合查看。
- 评审是规则而非语义评审，无法发现「报告合理但根因错误」。
- 后续需要在线看板、Remediator/Verifier 角色与跨 run 关联。
