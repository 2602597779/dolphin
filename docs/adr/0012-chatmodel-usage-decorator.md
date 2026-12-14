# ADR-0012：在 ChatModel 层采集 Token 与成本

## 状态
已采纳

## 背景
各 Agent 通过 `ChatClient.call().content()/entity()` 取结果时会丢掉 `ChatResponse` 的 usage 元数据；逐个改 Agent 既容易漏，也把计量逻辑散落到业务代码。成本需要统一、可聚合的口径。

## 决策
- `LlmUsageBeanPostProcessor` 包装容器内所有 `ChatModel` Bean 为 `UsageRecordingChatModel`，在 `call/stream` 后读取 usage。
- `LlmGuard` 用 `LlmUsageContext`（ThreadLocal）注入本次调用的 action；装饰器据此打 tag，调用结束恢复。
- `LlmUsageRecorder` 记录 Micrometer 指标：tokens（prompt/completion）、calls、cost。
- 成本由 `dolphin.llm.pricing` 价格表按每 1K token 估算；未配置价格的模型成本为 0，token 仍采集。
- offline 桩返回模拟 usage，离线演示可见指标。

## 后果
- 优点：业务代码零改动、新增 Agent 自动覆盖；offline/真实模型同一路径；指标可直接接 Grafana/告警。
- 代价：成本为估算，不含缓存/阶梯价；重试每次尝试都计费；流式 usage 若每 chunk 累计需按 provider 校准，存在重复计数风险。
- 未做：按租户/工单归因（需把 tenant 传入模型调用上下文）、`llm_usage` 落库、租户预算闸。
