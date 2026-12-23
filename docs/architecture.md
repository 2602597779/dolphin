# Dolphin 架构说明

> 定位：**企业级架构风格的 AI 工单处理内核参考实现**，不是生产系统。
> 本文只描述代码中真实存在的结构与边界；未接通的上下游统一见 [limitations.md](limitations.md)。

## 1. 系统上下文（C4 Context）

```mermaid
flowchart LR
    Customer[客户<br/>X-API-Key / Bearer] -->|提交/追问/评价| API[Dolphin 应用]
    Operator[运营<br/>X-Operator-Key / Bearer] -->|人工池/审批/知识库/指标| API
    Alert[Prometheus Alertmanager] -->|Webhook| API
    IM[钉钉 IM] -->|审批回调（验签+幂等）| API
    API -->|OpenAI 兼容协议| LLM[百炼 / 兼容端点]
    API -->|可选 HTTP| Cloud[云资源网关]
    API -->|可选 RocketMQ| MQ[(消息中间件)]
    API -->|可选 Redis / Qdrant| Ext[(Redis / Qdrant)]
    API --> DB[(H2 / MySQL)]
    API -->|Webhook| DingTalk[钉钉机器人]
    API -.->|/actuator/prometheus| Prom[Prometheus + Grafana]
```

默认 `offline`/单机形态零外部依赖：LLM 用桩、向量库用内存快照、通知直发、云数据源用模拟器。

## 2. 分层与包结构

```mermaid
flowchart TB
    subgraph Interfaces[接入层]
        TC[ticket.api<br/>工单/时间线/附件]
        IC[identity<br/>登录/JWT/refresh]
        KC[ticket.knowledge<br/>知识库/检索/outbox 运维]
        AC[alert / im / metrics / sla]
    end

    subgraph App[应用服务层]
        TS[TicketService / TicketRoundService]
        AS[ApprovalService]
        HP[HumanTicketPool]
        KBI[Knowledge*Service]
        NS[NotifySender]
    end

    subgraph Domain[编排与领域]
        G[TicketGraphConfig<br/>Spring AI Alibaba Graph]
        AG[agent / capability]
        AUTH[AuthorizationService / PermissionMatrix]
        SLA[sla / SlaMonitor]
    end

    subgraph Infra[基础设施]
        REPO[JPA repositories]
        JWT[JwtService / RefreshTokenService]
        CL[cloud / notify / ratelimit / rag]
        OBS[metrics / audit]
    end

    Interfaces --> App --> Domain --> Infra
```

## 3. 核心链路：受理即 202

```mermaid
sequenceDiagram
    participant C as 客户
    participant API as TicketController
    participant TS as TicketService
    participant ID as SubmitIdempotencyService
    participant Q as TicketGraphRunner/线程池
    participant G as Graph
    participant DB as DB

    C->>API: POST /api/tickets/submit (requestId?)
    API->>ID: findTicket(scope, requestId)
    alt 命中幂等
        ID-->>API: 首次 ticketId
        API-->>C: 202 duplicated=true
    else 首次
        API->>TS: create + 首条消息 + PROCESSING
        TS->>DB: 落库
        API->>Q: enqueueSubmitRound
        Q-->>API: accepted
        API->>ID: recordOrGet(scope, requestId, ticketId)
        API-->>C: 202 + poll/events
        Q->>G: 异步执行图
        G->>DB: 节点状态/审批/审计/质检
    end
```

关键点：
- HTTP 线程只做校验、受理闸门（条件 UPDATE）与落库，图执行在独立有界线程池；队列满 **拒绝并转人工**（503），不静默积压。
- `GET /{id}/status` 轮询、`GET /{id}/events` SSE、`GET /{id}/timeline` 回放节点轨迹。
- 提交幂等：`request_idempotency(scope, idem_key)` 唯一约束，scope 绑定租户/内部渠道，避免跨租户命中。

## 4. 工单状态图

```mermaid
flowchart LR
    TRIAGE[triage] -->|知识类| KB[kbAnswer]
    TRIAGE -->|故障类| DIAG[diagnosis]
    TRIAGE -->|高风险| ESC[escalate]
    DIAG --> REPLY[reply]
    KB --> REPLY
    REPLY -->|需审批| APPR[approval]
    REPLY -->|可直接执行| EXEC[execute]
    REPLY -->|需人工| ESC
    APPR --> EXEC
    EXEC -->|已解决| FU[followup]
    EXEC -->|失败/不可执行| ESC
    FU --> END
    ESC --> END
```

节点统一经过审计与审批令牌校验；`followup` 产出客户可见结论并触发质检/知识沉淀。

## 5. 认证与授权

```mermaid
flowchart LR
    REQ[HTTP] --> FILTER[ApiKeyAuthFilter]
    FILTER -->|Bearer 优先| JWT[JwtService.verify<br/>HS256 + iss/exp]
    FILTER -->|兼容| KEY[X-Operator-Key / X-API-Key]
    JWT --> PRIN[Principal]
    KEY --> PRIN
    PRIN --> INT[AuthorizationInterceptor<br/>@RequirePermission]
    PRIN --> VIS[AuthorizationService<br/>租户/team 数据范围]
```

- 角色：CUSTOMER / VIEWER / AGENT / APPROVER / ADMIN，权限矩阵集中定义。
- 运营数据范围：本 team + 未指派共享；ADMIN 全量；客户仅本租户，跨范围返回 404 不泄露存在性。
- Access token 30m；refresh token 不透明随机串，服务端只存 SHA-256，轮换 + 空闲超时 + 记住我 + 全端撤销。

## 6. 数据与派生索引

```mermaid
flowchart LR
    TX[文章发布/归档事务] -->|同事务| OUT[(kb_index_outbox PENDING)]
    OUT -->|afterCommit 立即消费| IDX[索引器]
    OUT -->|定时重试/滞留回收| IDX
    IDX --> VS[(向量库: 内存快照 / Qdrant)]
    ADMIN[运维接口] -->|查询 FAILED / 重放| OUT
```

- `kb_index_outbox` 把「业务状态提交」与「向量写入」解耦；失败可重试，超限停在 FAILED 等人工重放。
- 运维入口：`GET /api/admin/knowledge/outbox?status=FAILED`、`POST /api/admin/knowledge/outbox/{id}/retry`、`POST .../drain`。

## 7. 横切能力

| 能力 | 实现 | 边界 |
| --- | --- | --- |
| 可观测 | Micrometer + `/actuator/prometheus`；业务指标定时快照 8 个 Gauge | 采集端需自行部署 |
| 审计 | 结构化审计 + actor/actor_type + PII 脱敏 | 到期清理，不做 WORM |
| 限流 | 凭证固定窗口 + 租户日配额；local/Redis 计数 | Redis 未 live 验证 |
| 通知 | direct / 进程内 MQ / RocketMQ；客户结果 webhook outbox | 进程内实现重启丢未消费；客户 webhook 未 live 验证 |
| LLM 保护 | 全局并发信号量 + 重试退避 | 额度依赖下游 |
| 韧性 | 出站熔断、队列有界、拒绝即转人工 | 无跨机房容灾 |

## 8. 变更管理（V17）

```mermaid
stateDiagram-v2
    [*] --> DRAFT: create (CHANGE_MANAGE)
    DRAFT --> PENDING_APPROVAL: submit
    PENDING_APPROVAL --> PENDING_APPROVAL: approve (未达会签数)
    PENDING_APPROVAL --> APPROVED: 批准数 >= requiredApprovals
    PENDING_APPROVAL --> REJECTED: 任一驳回
    APPROVED --> SUCCEEDED: execute success
    APPROVED --> FAILED: execute failed
    SUCCEEDED --> ROLLED_BACK: rollback
    FAILED --> ROLLED_BACK: rollback
    DRAFT --> CANCELLED
    PENDING_APPROVAL --> CANCELLED
    APPROVED --> CANCELLED
    SUCCEEDED --> SUCCEEDED: verify (记录结论)
```

- 变更单与工单是多对一：`change_request.ticket_id` 可空，空=独立计划变更。
- 会签：`change_approval(change_id, approver)` 唯一，累计不同审批人的批准票；同一人不能重复投票。
- 发起人不能审批自己的变更（ADMIN 除外），避免自审自批。
- 可见性：关联工单的变更沿用工单的客户租户/运营 team 范围；独立变更仅运营可见。
- 边界：执行/验证为确定性状态推进，真实云操作仍由编排层调用既有 `ActionExecutor`/`CloudApi`；本模块不直接发起外部写操作。

### 8.1 工单执行链联动（V18）

```mermaid
flowchart LR
    REPLY[reply] -->|需审批动作| PREP[changePrepare<br/>openForAction]
    PREP --> APPROVAL[approval 中断]
    APPROVAL -->|批准/驳回| SYNC1[ChangeService.applyTicketDecision<br/>APPROVED/REJECTED]
    APPROVAL --> EXEC[execute]
    EXEC -->|SUCCESS/SKIPPED| SYNC2[applyExecutionResult<br/>SUCCEEDED]
    EXEC -->|其余| SYNC3[applyExecutionResult<br/>FAILED]
```

- 图只依赖 ticket 侧接口 `ChangeRecorder`，实现 `ActionChangeRecorder` 在 change 包，避免 ticket↔change 模块成环。
- 审批联动走领域事件 `ApprovalDecisionRecordedEvent`（change 包监听），执行结果由 execute 节点直接回报。
- 幂等：同一 `ticket_id + source_action + source_target` 的未终结变更复用；终态后允许重新建单。
- 免审批动作/无动作工单不建变更；建单失败只留痕，不阻断工单审批（执行门禁仍由一次性令牌兜底）。

## 9. 自动派单（技能路由）

```mermaid
flowchart LR
    ESC[escalateHuman] --> ADD[HumanTicketPool.add]
    ADD --> ROUTER[TicketRouter]
    ROUTER -->|命中规则| ASSIGN[TicketService.assign<br/>team/assignee + 审计]
    ROUTER -->|未命中| POOL[共享池 WAITING]
    ASSIGN --> POOL
```

- 规则来自 `dolphin.routing.rules`（分类/子分类 → 团队/处理人），按声明顺序第一条命中。
- 路由在转人工落库前执行，指派对人工池的 team 可见性立即生效。
- 未命中不强制指派，继续由共享池认领，避免把工单塞进错误团队。

## 10. Prompt 版本化与离线评测

```mermaid
flowchart LR
    CFG[dolphin.prompts.active.*] --> RESOLVE[PromptLoader 解析 active 版本]
    MAN[prompts/manifest.yml] --> RESOLVE
    RESOLVE -->|文件缺失| FAIL[启动失败]
    RESOLVE --> FILE[prompts/id/version.st]
    FILE --> AGENT[Triage/Diagnosis/KbAnswer/Reply/Quality]
    EVAL[triage/reply 评测集] --> GATE[准确率/契约阈值]
    CONTRACT[Prompt 契约测试] --> GATE
    GATE -->|低于阈值| RED[构建失败]
```

- 版本来源优先级：`dolphin.prompts.active.<id>` > manifest 的 active > v1。
- 启动校验 active 文件存在，缺失即失败；加载器打印活跃版本。
- 门禁：分诊准确率 ≥0.90、回复措辞契约 100%、Prompt 关键约束不可缺失。
- 边界：offline 评测验证流水线与契约，不代表真实模型效果；无 A/B 灰度、在线编辑、Prompt 级成本归因。

## 11. Token / 成本采集

```mermaid
flowchart LR
    AGENT[Agent] --> GUARD[LlmGuard.call<br/>设置 action 上下文]
    GUARD --> CC[ChatClient]
    CC --> DEC[UsageRecordingChatModel<br/>装饰所有 ChatModel Bean]
    DEC --> MODEL[真实模型 / 离线桩]
    MODEL --> DEC
    DEC -->|usage| REC[LlmUsageRecorder]
    REC --> M[Micrometer:<br/>tokens / calls / cost]
```

- `LlmUsageBeanPostProcessor` 包装容器内所有 `ChatModel`，offline 与真实模型走同一条采集路径。
- `LlmGuard` 通过 `LlmUsageContext` 注入本次调用的 action，作为指标 tag；调用结束恢复上下文。
- 价格表 `dolphin.llm.pricing` 按每 1K token 输入/输出单价估算成本；未配置则成本为 0。
- 边界：重试每次尝试都计费；流式 usage 语义需按 provider 校准；暂无租户/工单归因与预算闸。

## 12. Groundedness（确定性支撑度）

```mermaid
flowchart LR
    RET[检索证据] --> LLM[模型回答]
    ANSWER[模型回答] --> CHECK[GroundednessChecker]
    RET --> CHECK
    CHECK -->|提取 ID/端口/错误码| COMPARE[词面核对]
    COMPARE -->|全部有出处| OK[audit: ok + metrics]
    COMPARE -->|存在无出处事实| WARN[audit: groundedness:unsupported]
    OK --> OUT[返回原回答]
    WARN --> OUT
```

- 事实提取：资源/订单 ID + 两位以上数字；行首列表序号先剔除。
- 无证据 → `no_evidence`，不判负；有证据但事实缺失 → `unsupported`。
- 当前只记录指标/审计，不改写回答；自动降级或转人工需结合产品口径另行评审。
- 边界：词面代理，不等于语义蕴含；LLM-as-judge 未接入。

## 13. 客户结果通知（V19）

```mermaid
flowchart LR
    OUT[TicketOutcomeEvent<br/>CLOSED/ESCALATED] --> LISTENER[capability 监听器]
    LISTENER --> OUTBOX[(customer_notification_outbox<br/>PENDING)]
    OUTBOX -->|提交后立即| SEND[CustomerNotifier<br/>WEBHOOK]
    OUTBOX -->|定时到期| JOB[CustomerNotificationOutboxJob]
    JOB --> SEND
    SEND -->|失败| RETRY[PENDING + 退避]
    RETRY -->|达上限| DEAD[DEAD → 运维重放]
```

- 事务内只落 outbox；外发失败不回滚结单。`PENDING → PROCESSING` 用条件更新抢占，多实例安全。
- 联系方式在 `customer_contact` 按租户配置；无联系方式只记日志，不影响工单。
- 事件只带 `ticketId/tenantId/status/message`，ticket 与 notify 模块互不依赖，监听器放在 capability 层。

## 14. Agent 轨迹与评测（V20）

```mermaid
flowchart LR
    AGENT[DiagnosisAgent] --> CTX[AgentRunContext]
    CTX --> REC[AgentTraceRecorder]
    AGENT --> TOOL[TracedToolCallback]
    TOOL --> CTX
    LLM[LlmUsageRecorder] -->|usage listener| CTX
    REC --> RUN[(agent_run)]
    REC --> STEP[(agent_step)]
    RUN --> API[AgentTraceController]
    STEP --> API
```

- run/step 两级：run 记任务结果/成本/耗时，step 记 `PLAN/TOOL/OBSERVE/REPLAN/SYNTHESIZE/REVIEW`。
- 工具埋点通过 Spring AI `ToolCallback` 装饰器完成，不改工具实现；无上下文时零开销。
- 摘要脱敏 + 截断 + SHA-256；完整输入不落库；recorder 用 `REQUIRES_NEW` 行级事务，失败 fail-soft。
- 查询按工单数据范围鉴权；运营全局查询需 `METRICS_READ`。
- 评测用 scripted tool calls 做轨迹断言（必调工具/最大步数/禁用工具/异常），后续 B/C/D 复用。
- B.3 的 `PlanningVsLegacyEvalTest` 在同一批剧本上对照 legacy 与 planning：证据覆盖、工具调用数、根因收敛、重规划可见性、零证据转人工、写工具拦截；模型/工具输出为脚本桩。

## 15. 规划式诊断（B）

```mermaid
flowchart LR
    CTX[工单上下文] --> PLAN[Plan<br/>假设/步骤/停止条件]
    PLAN --> ACT[Act<br/>白名单只读工具]
    ACT --> OBS[Observe<br/>证据是否充分]
    OBS -->|replan| REPLAN[Replan<br/>≤2 次]
    REPLAN --> ACT
    OBS -->|enough| SYN[Synthesize<br/>报告 + PROPOSAL]
    SYN --> OUT[DiagnosisOutcome]
```

- 循环由 Java 控制，模型只做计划/观测解释/综合；`PlanningModel` 是模型边界，离线测试注入脚本实现。
- 预算：步数、重规划次数、token、时长；预算耗尽/非法工具/工具异常/无证据 fail-closed 转人工。
- 只读工具白名单：`getInstanceStatus/getMetrics/getLogs/getActiveAlerts/searchSimilarTickets/getServiceTopology/getRecentChanges/searchSimilarIncidents`；写操作仍走审批令牌 + 执行器。
- `getServiceTopology` 目前是确定性模拟拓扑；`getRecentChanges` 读真实 `change_request` 台账（CI + 时间窗摘要）。为避免 ticket → change 反向依赖形成新模块环，消费方定义 `RecentChangeQuery` 端口，由 `ChangeService` 实现。
- 开关 `dolphin.agent.planning.enabled` 默认关闭，关闭时回退原 `DiagnosisAgent`。
- 轨迹复用 V20：`PLAN/ACT/TOOL/OBSERVE/REPLAN/SYNTHESIZE` 与 `stopReason` 可在工单轨迹接口回放。

## 16. 多 Agent 协作（C）

```mermaid
flowchart LR
    CM1[COMMANDER<br/>派发] --> INV[INVESTIGATOR<br/>legacy / planning 诊断]
    INV --> REV[REVIEWER<br/>确定性规则评审]
    REV -->|有写建议| REM[REMEDIATOR<br/>生成处置意图]
    REM --> VER[VERIFIER<br/>动作注册/目标校验]
    REV -->|无写建议| CM2[COMMANDER<br/>进入审批/执行]
    VER -->|通过| CM2
    REV -->|拒绝| HUMAN[转人工]
    VER -->|拒绝| HUMAN
```

- 调查角色通过 `Investigator` 函数接口注入，复用既有诊断实现，不重复推理。
- 评审不调用模型：契约非法/报告为空/置信度低于阈值拒绝；无写操作建议通过。
- `REMEDIATOR` 只生成意图文本，不执行；`VERIFIER` 校验动作已在 `ActionRegistry` 注册且目标非空，失败转人工。真实执行仍在审批令牌 + `ActionExecutor`。
- `AgentBoard` 记录角色产出与 handoff；协作 run 以 `diagnosis-multi`/`MULTI` 写 V20，并产生 `agent-handoff` 审计事件。
- 父子轨迹：子 run 自动写 `parent_run_id`（V22），`/api/admin/agent-runs/{runId}/children` 查询协作树。
- 开关 `dolphin.agent.multi-agent.enabled` 默认关闭；调查异常、评审拒绝与校验失败都收敛为 `proposalInvalid=true` 转人工。
- 边界：只有诊断/意图校验阶段协作；无在线实时看板与多模型并发协商。

## 17. 长期情景记忆（D，V21）

```mermaid
flowchart LR
    CLOSE[工单 CLOSED] --> CAP[IncidentMemoryService<br/>沉淀症状/处置/质量分]
    CAP --> DB[(incident_episode)]
    DIAG[诊断入口<br/>绑定租户作用域] --> TOOL[searchSimilarIncidents]
    TOOL --> RANK[词面相似度<br/>相似度→质量分]
    RANK --> DB
```

- `incident_episode` 按租户 + 创建时间建索引；沉淀失败只告警，不影响结单。
- 召回是确定性词面匹配（中文单字/双字、英文数字按词），离线可测；后续可替换为向量检索。
- 模型工具参数不含 `tenantId`，由 `IncidentTenantContext` 在诊断入口绑定，避免模型越权选择租户。
- 工具 `searchSimilarIncidents` 同时接入 legacy 诊断与 planning 白名单。
- 边界：非语义检索；根因未结构化；质量分暂取 CSAT 归一值。

## 18. Agent 平台控制面（V23）

```mermaid
flowchart LR
    ADMIN[ADMIN<br/>PLATFORM_MANAGE] --> API[/api/admin/platform/*]
    API --> REG[(agent_definition<br/>tool_definition)]
    REG --> GATE{运行期判定}
    GATE -->|Agent 停用| FALLBACK[回退 legacy]
    GATE -->|工具停用| BLOCK[规划白名单不可用]
```

- Agent 定义含版本、阶段、负责人、启停；工具定义含 READ/WRITE 风险与启停。
- 运行期只收紧：`planning-diagnosis`/`multi-agent` 台账停用回退 legacy；工具台账停用使规划白名单判定失败（fail-closed）。
- 静态白名单仍是事实来源，台账启用不能放开未注册工具；台账缺行按启用处理。
- 写操作走 `PLATFORM_MANAGE`（仅 ADMIN）并留审计。

## 19. 事故管理（V24）

```mermaid
flowchart LR
    AM[Alertmanager webhook] --> DEDUP[告警去重]
    DEDUP --> INC[IncidentService<br/>按 CI/规则聚合]
    INC --> DB[(incident)]
    INC --> M[dolphin.incidents]
    OPS[INCIDENT_MANAGE] --> ACK[确认/解决]
    ACK --> DB
```

- 事故与工单解耦：工单是单次诉求，事故是告警簇；`primary_ticket_id` 保留关联。
- 聚合键为 `ci:<instance/service/job>` 或 `alert:<rule>`；未解决事故合并，严重度按 P1>P2>P3 升级。
- 状态机 `OPEN → ACKNOWLEDGED → RESOLVED`，解决必须写复盘摘要。
- 聚合失败不影响告警受理与诊断主链路。

## 20. 配置切换（默认单机，接口留口）

| 维度 | 默认 | 可选 |
| --- | --- | --- |
| 数据库 | H2 文件 | MySQL profile |
| 向量库 | 内存快照 | Qdrant REST |
| 通知 | direct | mq / rocketmq |
| 限流存储 | local | redis |
| 会话存储 | local | jdbc 共享表 |
| 图任务队列 | 本地线程池 | jdbc 共享任务表 |
| 工单号 | local | worker 号段 |
| 云数据源 | sim | http |

每处切换都是「两套真实实现」，不是空接口占位。
