# ADR-0013：先用确定性检查做 Groundedness

## 状态
已采纳

## 背景
RAG 回答流畅不等于有依据。LLM-as-judge 能判语义支撑，但每次多一次模型成本，且有偏差；在作品集阶段先要拦住最危险、最可验证的幻觉：编造实例 ID、端口、错误码。

## 决策
- `GroundednessChecker` 提取回答中的资源/订单 ID 与两位以上数字（剔除行首列表序号），检查是否出现在检索证据中。
- 无证据 → `no_evidence`，不判负；有证据但事实缺失 → `unsupported`。
- 指标：`dolphin.knowledge.groundedness{outcome}` 与 `fact_coverage` 分布。
- 接入工单 `kbAnswer`（审计 `groundedness:unsupported`）与聊天 RAG（WARN 日志）。
- 当前**只留痕，不改写回答、不自动转人工**。

## 后果
- 优点：零额外模型成本、确定性、可直接回归；能拦住最常见的资源 ID/端口/错误码幻觉。
- 代价：词面匹配只是代理，可能漏掉语义层面的不支撑，也可能把合理改写误报；无证据场景不做判断。
- 未做：LLM-as-judge、按 unsupported 自动降级/转人工、按租户/工单聚合与告警。
