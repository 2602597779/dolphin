# ADR 0014：工单结果闭环（人工收尾 / 变更联动 / 客户通知）

- 状态：Accepted
- 日期：2026-12-16

## 背景

单工单内「分诊 → 处理 → 审批 → 执行 → 结单」已闭环，但存在三个接缝：

1. 人工完结绕过异步质检与知识沉淀；质检驳回只改状态，不重新回到人工池。
2. 高风险写操作虽会建变更单，但工单执行链不自动建单，审批/执行结果也不回写变更，形成两套割裂的生命周期。
3. 结单/转人工结果只留在工单线程，客户没有可配置的出站触达通道。

## 决策

### 3.1 人工收尾与 AI 结单同口径

- `HumanTicketPool.resolve` 结单后调度 `QualityReviewService.reviewAsync` 并 `createDraftFromTicket`。
- 知识草稿按 `source_ticket_id` 去重，重开/重结不重复建。
- 质检 REJECT 发布 `QualityReviewRejectedEvent`，由监听器重新 `HumanTicketPool.add`，避免服务间构造环。

### 3.2 变更单接入工单执行链

- V18 给 `change_request` 增加 `source_action/source_target`。
- 图新增 `changePrepare` 节点：需审批写操作在 `interruptBefore(approval)` 之前建单；同工单+动作+目标的未终结变更复用。
- 审批决策通过 `ApprovalDecisionRecordedEvent` 回写 `APPROVED/REJECTED`；执行结果由 execute 节点回写 `SUCCEEDED/FAILED`。
- ticket 侧只依赖 `ChangeRecorder` 接口，实现放在 change 包；依赖方向保持单向，架构门禁不得新增环。

### 3.3 客户结果通知 outbox

- V19：`customer_contact` 存租户联系方式；`customer_notification_outbox` 存待发通知。
- 事务内只写 outbox，提交后尽力发送；失败指数退避重试，达上限转 DEAD，运维接口可重放。
- 结果事件 `TicketOutcomeEvent(ticketId, tenantId, status, message)` 由 ticket 侧发布，监听器放 capability 层，避免 ticket↔notify 依赖。
- 无联系方式只记日志，不阻断工单主流程。

## 后果

正向：

- 人工与 AI 结单治理口径一致；驳回不再“静默重开”。
- 工单审批与变更状态同源，执行失败可沿变更链路回滚/验证。
- 客户结果触达具备至少一次投递语义与可观测积压/死信。

代价与边界：

- 客户 webhook 未做真实网关 live 验证；仅 WEBHOOK 通道。
- 变更建单失败 fail-soft，可能出现“工单已执行但无变更单”的审计缺口（执行门禁仍由令牌兜底）。
- 通知内容未做模板管理；外发前仅依赖调用方传入的客户可见终稿。
