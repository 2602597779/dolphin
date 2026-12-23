# Dolphin — 云服务工单多智能体系统

> 架构与边界：[docs/architecture.md](docs/architecture.md) · 已知限制：[docs/limitations.md](docs/limitations.md) · 架构决策：[docs/adr/](docs/adr/)

## 离线演示（offline profile）

无需任何外部 API Key、无需联网，即可完整跑通工单多 Agent 演示链路。

### 前置条件

无。不需要配置 `DOLPHIN_API_KEY`，不需要任何 LLM/Embedding 服务端点。

### 启动命令

```powershell
# 项目未带 Maven Wrapper，用本机 mvn（或 IDEA 自带：D:\IntelliJ IDEA 2025.3.4\plugins\maven\lib\maven3\bin\mvn.cmd）
mvn spring-boot:run "-Dspring-boot.run.profiles=offline"
# 或打包后直接运行:
mvn -q package -DskipTests; java -jar target\dolphin-0.0.1-SNAPSHOT.jar --spring.profiles.active=offline
```

启动日志可见 `The following 1 profile is active: "offline"` 与 `[rag] 种子知识灌入完成,共 7 篇`（Embedding 桩离线生效）。

> 提示：Windows PowerShell 下 curl 内联中文 JSON 易踩编码坑，建议把请求体存为 **UTF-8（无 BOM）** 文件后用 `--data-binary "@文件"` 发送。以下输出均为本机真实运行结果。

### 演示 Agent 能力（规划 + 多 Agent）

默认 offline 走 legacy 诊断；叠加 `demo-agent` profile 会打开规划式诊断与多 Agent 协作：

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=offline,demo-agent"
```

提交工单后可从 `GET /api/tickets/{id}/agent-trace` 看到 `PLAN/ACT/OBSERVE/REPLAN/SYNTHESIZE`、`DISPATCH/REVIEW/REMEDIATE/VERIFY`，以及协作 run 的父子轨迹。

### 鉴权（租户模型）：所有 /api/tickets 请求须携带 X-API-Key

启动时自动灌入两个演示租户（生产环境由客户入驻流程发钥，demo key 仅限离线演示）：

| 客户 | API-Key |
|---|---|
| 海豚云客户A | `ak-demo-cust-001` |
| 海豚云客户B | `ak-demo-cust-002` |

无 Key / 错误 Key / 已吊销 Key 统一返回 `401`（不区分文案，避免 key 探测）；工单按客户归属隔离：**A 查不到 B 的工单（404 不泄露存在性）**，列表接口只看本客户。以下剧本均以客户A 的 Key 发起。

```bash
# 无 Key 访问被拒:
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "Content-Type: application/json" --data-binary "@body1.json"
# → {"error":"认证失败:请提供有效的 X-API-Key"}   (HTTP 401)

# 客户A 提交(带 Key),随后客户B 查不到这条单:
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@body1.json"
# → {"ticketId":"T...","status":"CLOSED",...}
curl.exe -s http://localhost:8080/api/tickets/{ticketId} -H "X-API-Key: ak-demo-cust-002"
# → {"error":"工单不存在: T..."}   (HTTP 404,租户隔离生效)

# 客户A 看自己的工单列表(新→旧,可按状态过滤):
curl.exe -s "http://localhost:8080/api/tickets?limit=20" -H "X-API-Key: ak-demo-cust-001"
# → {"tickets":[{"ticketId":"T...","status":"CLOSED"},...],"count":N}
```

说明：告警 webhook、IM 回调由各自的签名/网络边界保护，不走客户鉴权；人工工单池、指标、知识库等运营侧接口走 **运营人员鉴权**（见下）。

### 鉴权（运营人员 RBAC）：X-Operator-Key + 固定角色矩阵

客户与运营人员是两套身份：客户 `X-API-Key` 只代表租户，运营 `X-Operator-Key` 才携带角色。启动时自动灌入四个演示运营人员（demo key 仅限离线演示，生产由统一身份/入驻流程发放）：

| 运营人员 | API-Key | 角色 | 能力 |
|---|---|---|---|
| 运营管理员 | `op-demo-admin` | `ADMIN` | 全部权限（含代完结人工任务） |
| 审批专员 | `op-demo-approver` | `APPROVER` | 审批任意工单、审核知识、看指标/人工池 |
| 客服坐席 | `op-demo-agent` | `AGENT` | 认领/完结本人人工任务、写知识草稿、看指标/人工池 |
| 只读运营 | `op-demo-viewer` | `VIEWER` | 只读指标/人工池/工单/知识 |

权限矩阵集中在 `com.dolphin.identity.PermissionMatrix`；Web 层用 `@RequirePermission` + `AuthorizationInterceptor` 裁决（未认证 401、角色不足 403）。审批人/认领人/完结人一律取自安全上下文，**请求体里的 `approver` / `owner` 不再采信**；审计落 `actor` / `actor_type`。

**Phase 2：team 数据范围**（`AuthorizationService` + SQL 下推）：

| 主体 | 可见范围 |
|---|---|
| `ADMIN` / `SYSTEM` | 全部租户、全部 team |
| `CUSTOMER` | 仅本租户工单（跨租户 404） |
| `AGENT` / `APPROVER` / `VIEWER` | **本 team 的工单 + 未指派 team 的共享工单**；跨 team 已指派工单一律 404，不泄露存在性 |
| 无 team 的运营 | 只看未指派共享工单 |

- 查询在 SQL 层用 `team_id = :teamId or team_id is null` 下推，不做内存过滤；
- 人工池列表、认领、完结、时间线、附件沿用同一口径；跨 team 认领返回 404；
- 未指派工单作为共享队列对所有运营可见，避免“新单无人能认领”；指标仍为全租户聚合，仅受 `METRICS_READ` 控制。

**登录与 JWT**（`POST /api/auth/login`）：

```bash
# 演示账号的密码 = 对应 demo key(生产由入驻流程发放)
curl.exe -s -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  --data-binary "{\"username\":\"agent\",\"password\":\"op-demo-agent\"}"
# → {"token":"eyJ...","tokenType":"Bearer","expiresIn":28800,"user":{...}}

curl.exe -s http://localhost:8080/api/human-tickets \
  -H "Authorization: Bearer eyJ..."
```

**会话策略（access + refresh）**：

| 配置 | 默认 | 行为 |
|---|---|---|
| `dolphin.auth.jwt.ttl` | 30 分钟 | 业务请求携带的 access token；过期后客户端静默刷新 |
| `dolphin.auth.refresh.ttl` | 14 天 | 普通登录的绝对会话上限 |
| `dolphin.auth.refresh.idle-timeout` | 60 分钟 | 超过该时长未刷新 → 撤销会话，需要重新登录 |
| `dolphin.auth.refresh.remember-me-ttl` | 30 天 | 勾选「记住我」：上限更长，且不因空闲退出 |

- **刷新轮换**：`POST /api/auth/refresh` 用 refresh token 换新 access + 新 refresh，旧 refresh 立即作废（重放 401）。
- **登出**：`POST /api/auth/logout` 幂等撤销当前 refresh；access 在到期前仍有效，但无法续期。
- **禁用联动**：刷新时重新加载用户并校验 `enabled`，禁用账号立即失效；`RefreshTokenService.revokeAll` 支持全端下线。
- refresh token 是不透明随机串（256-bit），服务端只存 SHA-256；不塞进 JWT，避免撤销难题。
- 零第三方依赖 HS256（JDK `HmacSHA256` + Base64URL）；只接受 `alg=HS256`，签名常量时间比较，强校验 `iss/exp`；篡改/过期/算法混淆一律 401。
- 密码 PBKDF2-HMAC-SHA256 + 随机盐（`password_hash` 列，V14）；历史 SHA-256 账号首次登录成功后**透明升级**。
- `X-Operator-Key` 继续兼容（demo/旧客户端），Bearer 优先；两者都不影响客户 `X-API-Key` 与租户隔离。
- 生产必须注入 `DOLPHIN_AUTH_JWT_SECRET`（≥32 字节）；未配置时启动随机生成并 WARN，重启后旧令牌失效。

```bash
# 刷新(旧 refresh 随即失效)
curl.exe -s -X POST http://localhost:8080/api/auth/refresh \
  -H "Content-Type: application/json" \
  --data-binary "{\"refreshToken\":\"<refresh>\"}"

# 登出
curl.exe -s -X POST http://localhost:8080/api/auth/logout \
  -H "Content-Type: application/json" \
  --data-binary "{\"refreshToken\":\"<refresh>\"}"
```

```bash
# 运营侧接口无凭证 → 401;客户 key 调运营接口 → 403
curl.exe -s http://localhost:8080/api/metrics/summary
# → {"error":"未认证:请提供有效的访问凭证"}   (HTTP 401)

# 审批专员审批(请求体伪造 approver 不生效,决策人=审批专员)
curl.exe -s -X POST http://localhost:8080/api/tickets/{id}/approve \
  -H "X-Operator-Key: op-demo-approver" -H "Content-Type: application/json" \
  --data-binary "{\"approved\":true,\"approver\":\"hacker\",\"reason\":\"ok\"}"
# → 202;approval_decision.approver=审批专员, approver_role=APPROVER
```

> 注：以下剧本的响应样例录制于 O8 异步化之前（当时 submit 同步返回终稿）。当前 submit/approve/reply 均为**受理即 202**（图执行异步进行），响应体形如 `{"ticketId":"...","status":"PROCESSING","accepted":true,"poll":"/api/tickets/{id}/status","events":"/api/tickets/{id}/events"}`；客户端轮询 `GET /{id}/status` 至 `done=true`，或订阅 `GET /{id}/events`(SSE) 获取终稿。工单终态、时间线与审计行为与样例一致。

### 工单域模型（V6）

工单不再只有 `rawMessage + status`，已补齐可支撑分类、指派、满意度与报表的字段：

| 字段 | 说明 |
|---|---|
| `title` | 标题；创建时为空则按原文截断派生 |
| `category` / `subcategory` | 分诊落库：`category=type`(故障/咨询)，`subcategory=product`(产品线) |
| `tags` | 标签，创建时可带，`PUT /{id}/tags` 覆盖 |
| `channel` | 来源：`API` / `CHAT` / `IM` / `ALERT` |
| `assignee` / `teamId` | 处理人/团队；人工池认领自动指派，`POST /{id}/assign` 显式指派 |
| `resolutionCode` | 解决码：自动结单 `AUTO`，人工结单 `HUMAN_RESOLVED` |
| `reopenCount` | 重开次数（CLOSED → 非 CLOSED 时 +1） |
| `csatScore` | 客户满意度 1~5，仅结单后可评 |
| `ticket_attachment` | 附件元数据（文件名/大小/URL，不接对象存储） |

```bash
# 提交时带标题/标签
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" \
  -H "Content-Type: application/json" \
  --data-binary "{\"message\":\"ECS 连不上\",\"title\":\"ECS 连接故障\",\"tags\":[\"ecs\",\"network\"]}"

# 运营指派(AGENT/ADMIN)
curl.exe -s -X POST http://localhost:8080/api/tickets/{id}/assign \
  -H "X-Operator-Key: op-demo-agent" -H "Content-Type: application/json" \
  --data-binary "{\"assignee\":\"客服坐席\",\"teamId\":\"team-ops\"}"

# 客户结单后评价
curl.exe -s -X POST http://localhost:8080/api/tickets/{id}/csat -H "X-API-Key: ak-demo-cust-001" \
  -H "Content-Type: application/json" --data-binary "{\"score\":5}"

# 附件登记/查询(租户隔离)
curl.exe -s -X POST http://localhost:8080/api/tickets/{id}/attachments -H "X-API-Key: ak-demo-cust-001" \
  -H "Content-Type: application/json" \
  --data-binary "{\"filename\":\"error.log\",\"sizeBytes\":1024,\"url\":\"https://files.example/error.log\"}"
curl.exe -s http://localhost:8080/api/tickets/{id}/attachments -H "X-API-Key: ak-demo-cust-001"
```

指标 `GET /api/metrics/summary` 新增 `csat`：样本量、平均分（1~5）、结单工单参评率。

### 剧本 1：咨询 → 知识问答 → 直接结单

请求（`body1.json`）：

```bash
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@body1.json"
```

```json
{"message":"SLB 健康检查不通过一般是什么原因？"}
```

实际响应（工单 `TMVRH8GIY`，状态 `CLOSED`，无待执行动作直达结单）：

```json
{
    "ticketId":  "TMVRH8GIY",
    "status":  "CLOSED",
    "replyDraft":  "您好,SLB 健康检查不通过通常与后端服务未正常监听、安全组未放行健康检查探测、健康检查路径或预期响应码配置不符、后端资源过载超时有关。建议您在控制台-负载均衡-监听器-健康检查中查看异常后端服务器,并按以上顺序逐项核对;如仍无法定位,可回复本工单由我们协助排查。",
    "finalReply":  "您好,SLB 健康检查不通过通常与后端服务未正常监听、安全组未放行健康检查探测、健康检查路径或预期响应码配置不符、后端资源过载超时有关。建议您在控制台-负载均衡-监听器-健康检查中查看异常后端服务器,并按以上顺序逐项核对;如仍无法定位,可回复本工单由我们协助排查。",
    "pendingAction":  ""
}
```

路由：`triage(咨询) → kbAnswer → reply → 无动作 → followup 结单`。

### 剧本 2：故障 → 诊断 → 审批中断 → approve 续跑执行 → 结单

提交（`body2.json`）：

```bash
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@body2.json"
```

```json
{"message":"服务器连不上了，帮我重启一下实例 i-abc123"}
```

实际响应——图在 approval 节点前 **中断**，状态 `PENDING_APPROVAL`（工单 `TMVRH8GMR`）：

```json
{
    "ticketId":  "TMVRH8GMR",
    "status":  "PENDING_APPROVAL",
    "replyDraft":  "您好,关于实例 i-abc123 无法连接的问题:经诊断,实例操作系统疑似夯死导致远程连接无响应。重启实例属于变更操作,已提交人工审批,审批通过后将立即执行并同步结果;若处理后仍无法连接,我们将升级人工进一步排查系统盘与内核日志。给您带来不便敬请谅解。",
    "finalReply":  "",
    "pendingAction":  "restartInstance:i-demo"
}
```

审批前查询（GET 看到"待审批"）：

```bash
curl.exe -s http://localhost:8080/api/tickets/TMVRH8GMR -H "X-API-Key: ak-demo-cust-001"
```

```json
{
    "ticketId":  "TMVRH8GMR",
    "status":  "PENDING_APPROVAL",
    "rawMessage":  "服务器连不上了，帮我重启一下实例 i-abc123"
}
```

人工审批通过（`approve.json` 内容 `{"approved":true}`）：

```bash
curl.exe -s -X POST http://localhost:8080/api/tickets/TMVRH8GMR/approve -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@approve.json"
```

```json
{
    "ticketId":  "TMVRH8GMR",
    "status":  "CLOSED",
    "replyDraft":  "您好,关于实例 i-abc123 无法连接的问题:经诊断,实例操作系统疑似夯死导致远程连接无响应。重启实例属于变更操作,已提交人工审批,审批通过后将立即执行并同步结果;若处理后仍无法连接,我们将升级人工进一步排查系统盘与内核日志。给您带来不便敬请谅解。",
    "finalReply":  "",
    "pendingAction":  "restartInstance:i-demo"
}
```

审批后查询（GET 看到"已结单"）：

```bash
curl.exe -s http://localhost:8080/api/tickets/TMVRH8GMR -H "X-API-Key: ak-demo-cust-001"
```

```json
{
    "ticketId":  "TMVRH8GMR",
    "status":  "CLOSED",
    "rawMessage":  "服务器连不上了，帮我重启一下实例 i-abc123"
}
```

resume 续跑执行链路的服务端审计日志（证明 restartInstance 真实走完 白名单→审批门禁→幂等→提交→真实轮询验证）：

```text
[graph] approval 读取决策 ticketId=TMVRQRXDP approved=true
[AUDIT] ticketId=TMVRQRXDP action=restartInstance:APPROVAL-TOKEN params=令牌校验通过(动作=restartInstance,剩余有效期=599s) target=i-abc123
[AUDIT] ticketId=TMVRQRXDP action=restartInstance params=target=i-abc123 approval=令牌已验证 risk=WRITE
[AUDIT] ticketId=TMVRQRXDP action=restartInstance:VERIFY params=通过:第3次轮询观测到状态 RUNNING,耗时 5s
```

路由：`triage(故障) → diagnosis(报告含"重启") → reply → 需审批动作 → approval 中断 → approve/resume → execute → followup 结单`。

### 剧本 3：故障 → 诊断 → 免审批动作直接执行 → 结单

请求（`body3.json`）：

```bash
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@body3.json"
```

```json
{"message":"帮安全组 sg-demo 开放 443 端口"}
```

实际响应（工单 `TMVRH8GPE`，`authorizeSecurityGroup` 免审批直接执行后结单，`finalReply` 附带处理结果）：

```json
{
    "ticketId":  "TMVRH8GPE",
    "status":  "CLOSED",
    "replyDraft":  "您好,关于 443 端口访问失败的问题:经诊断,安全组 sg-demo 入方向未放行 TCP 443。该配置变更风险低且可逆,系统将自动为您添加 443 端口放行规则,完成后请复测 HTTPS 访问;若仍有异常请回复本工单,我们将继续排查服务监听配置。",
    "finalReply":  "您好,关于 443 端口访问失败的问题:经诊断,安全组 sg-demo 入方向未放行 TCP 443。该配置变更风险低且可逆,系统将自动为您添加 443 端口放行规则,完成后请复测 HTTPS 访问;若仍有异常请回复本工单,我们将继续排查服务监听配置。\n\n处理结果:提交:已向安全组 sg-demo 添加规则:放行 TCP 443 | 验证:外部探测 localhost:57138 连通成功(第2次尝试)",
    "pendingAction":  "authorizeSecurityGroup:sg-demo:port=443"
}
```

服务端审计日志：

```text
[AUDIT] ticketId=TMVRH8GPE action=authorizeSecurityGroup params=target=sg-demo approved=true risk=WRITE
```

路由：`triage(故障) → diagnosis(报告含"安全组") → reply → 免审批动作 → execute → followup 结单`。

### 剧本 4：运营指标——上线效果可量化

运营指标 API 从工单台账/审批决策/人工池/审计日志聚合（运营侧接口，需 `X-Operator-Key`，角色至少 `VIEWER`）：

```bash
GET /api/metrics/summary                 # 全量汇总
GET /api/metrics/tickets?from=&to=       # 时间窗口报表(from/to 为 ISO-8601,缺省为全量)
GET /api/metrics/tickets?groupBy=tenant  # 下钻:tenant|agent|category|channel|priority|status
GET /api/metrics/tickets.csv?groupBy=status  # 同口径 CSV 导出(附件下载)
```

下钻分组返回 `groups[]`：每个维度键的创建/结单/超时留痕数、CSAT 样本与均分、MTTR 均值/中位数；空处理人/空分类保留为 `UNASSIGNED`/`UNCLASSIFIED` 占位，不静默丢样本。CSV 与 JSON 走同一聚合函数，导出数字可直接与页面复核。

口径：**自动化结单率** = CLOSED 且无人工池/审批介入 ÷ 总量；**人工升级率** = ESCALATED 或进过人工池 ÷ 总量；**审批触发率** = 待审批或已有决策 ÷ 总量；**质检通过率** = PASS ÷ (PASS+REJECTED)，契约无效不计分母；**MTTR** = 结单时间戳 - 创建时间的均值/中位数（质检驳回重开会清空结单时间、再次结单重新计时）。

复现：全新数据目录起服，以客户A 的 Key 提交 5 条工单——3 条咨询（自动结单）、1 条安全组 443（免审批直执结单）、1 条重启（审批通过后结单，approve 比提交晚了约半分钟，拉高了均值 MTTR）：

```bash
curl.exe -s -H "X-Operator-Key: op-demo-viewer" http://localhost:8080/api/metrics/summary
```

```json
{
    "generatedAt":  "2026-11-03T09:28:46.832232Z",
    "totalTickets":  5,
    "byStatus":  { "CLOSED":  5 },
    "closedTickets":  5,
    "automatedClosedTickets":  4,
    "automationRatePct":  80.0,
    "humanEscalatedTickets":  0,
    "escalationRatePct":  0.0,
    "approvalTickets":  1,
    "approvalRatePct":  20.0,
    "quality":  {
                    "reviewed":  5, "passed":  5, "rejected":  0,
                    "contractInvalid":  0, "passRatePct":  100.0
                },
    "mttr":  { "sampleSize":  5, "meanSeconds":  7.5, "medianSeconds":  0.1 }
}
```

手工复核：5 单全部结单；4 单全程无人介入（3 咨询 + 1 免审批直执）→ 自动化 4/5=80%；仅重启单走审批 → 20%；无转人工 → 0%；5 次异步质检全 PASS；MTTR 中位数 0.1s（自动闭环即时结单），均值被审批等待时间拉高到 7.5s。

```bash
curl.exe -s -H "X-Operator-Key: op-demo-viewer" "http://localhost:8080/api/metrics/tickets?from=2026-11-03T00:00:00Z"
```

```json
{
    "from":  "2026-11-03T00:00:00Z",
    "to":  "2026-11-03T09:29:52.324983700Z",
    "createdTickets":  5,
    "byStatus":  { "CLOSED":  5 },
    "byPriority":  { "P3":  5 },
    "daily":  [ { "date":  "2026-11-03", "created":  5, "closed":  5 } ],
    "closedTickets":  5,
    "mttr":  { "sampleSize":  5, "meanSeconds":  7.5, "medianSeconds":  0.1 }
}
```

（该输出录制于阶段 3 之前，`byPriority` 全为默认 P3；分诊接入 P1~P4 后，`summary` 会额外返回 `byPriority` 与 `sla` 字段（见剧本 5），此剧本复现时 3 条咨询为 P4、安全组为 P2、重启为 P1。非法时间参数返回 400。）

路由：`GET /api/metrics/** → MetricsService 聚合（JPQL 下推 count/group by + 审计事件分类）`。

### 剧本 5：SLA 优先级与超时自动升级——P1 单卡住 1 分钟，系统自己拉人

优先级为**确定性规则推导**（`SlaPriorityRules`，不依赖模型自觉）：分诊为**故障**且原文含宕机类信号（连不上/宕机/无法连接/不可用等）→ **P1**；普通故障 → **P2**；咨询 → **P4**；高危/超范围等其余类型及未分级老数据 → **P3** 兜底。各级别配双计时器（`dolphin.sla.response/resolve`，响应=产出客户可见回复、解决=CLOSED），`SlaMonitor` 周期巡检；超时一次性动作：落 `ticket.sla_breach_at` 留痕 → 未入池则升级人工池 → 审计 `sla-breach` → 钉钉加急（webhook 未配置自动降级日志，不中断流程）。已留痕工单后续扫描跳过（不重复加急）；已在池中被认领的只加急、不重置处理进度；超时升级只拉人不改工单状态，不阻断审批续跑。

复现（把 P1 解决时限调成 1 分钟、巡检 10 秒，全新数据目录起服）：

```bash
java -jar target/dolphin-0.0.1-SNAPSHOT.jar --spring.profiles.active=offline --dolphin.sla.resolve.P1=1m --dolphin.sla.scan-interval=10s --dolphin.sla.scan-initial-delay=10s
```

提交 P1 工单（`body2.json`，含"连不上"宕机信号 → 故障 + P1，重启动作需审批）后**故意不审批**，等约 1 分钟：

```bash
curl.exe -s -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@body2.json"
# → {"ticketId":"TMW1FPHNH1","status":"PENDING_APPROVAL","pendingAction":"restartInstance:i-abc123",...}
```

服务端日志（提交后整 1 分钟，巡检线程 `scheduling-1`）：

```text
09:24:54 [graph] triage 结果: {product=ECS, urgency=高, type=故障, priority=P1} priority=P1
09:26:02 [AUDIT] ticketId=TMW1FPHNH1 action=human-pool params=入队 reason=SLA超时:RESOLVE(优先级P1,已耗时1分钟,时限1分钟)
09:26:02 [AUDIT] ticketId=TMW1FPHNH1 action=sla-breach params=SLA超时:RESOLVE(优先级P1,已耗时1分钟,时限1分钟) 已升级人工池
09:26:02 [alert-notify] 未配置钉钉 webhook,降级日志通知。title=[SLA加急] 工单 TMW1FPHNH1
### [SLA加急] SLA超时:RESOLVE(优先级P1,已耗时1分钟,时限1分钟)
- 工单号:TMW1FPHNH1  - 优先级:P1  - 状态:PENDING_APPROVAL
- 原始诉求:ECS 服务器 i-abc123 连不上了,请帮我重启实例恢复
请尽快认领处理(POST /api/human-tickets/TMW1FPHNH1/claim)。
09:26:02 [sla] SLA超时:RESOLVE(优先级P1,已耗时1分钟,时限1分钟) ticketId=TMW1FPHNH1 priority=P1 age=1m notified=false
```

人工池（运营接口）已出现该单，`reason` 即超时口径：

```bash
curl.exe -s -H "X-Operator-Key: op-demo-agent" "http://localhost:8080/api/human-tickets?status=WAITING"
```

```json
{
    "total":  1,
    "tasks":  [
                  {
                      "ticketId":  "TMW1FPHNH1",
                      "reason":  "SLA超时:RESOLVE(优先级P1,已耗时1分钟,时限1分钟)",
                      "detail":  "原始诉求:ECS 服务器 i-abc123 连不上了,请帮我重启实例恢复",
                      "status":  "WAITING",
                      "owner":  "",
                      "resolvedBy":  null,
                      "createdAt":  "2026-11-04T01:26:02.893124Z",
                      "updatedAt":  "2026-11-04T01:26:02.893124Z"
                  }
              ]
}
```

指标接口同步反映（阶段 3 新增 `byPriority` 与 `sla`，SLA 达成率 = (总量 - 超时留痕) ÷ 总量）：

```bash
curl.exe -s -H "X-Operator-Key: op-demo-viewer" http://localhost:8080/api/metrics/summary
```

```json
{
    "generatedAt":  "2026-11-04T01:26:19.690608500Z",
    "totalTickets":  1,
    "byStatus":  { "PENDING_APPROVAL":  1 },
    "byPriority":  { "P1":  1 },
    "closedTickets":  0,
    "automatedClosedTickets":  0,
    "automationRatePct":  0.0,
    "humanEscalatedTickets":  1,
    "escalationRatePct":  100.0,
    "approvalTickets":  1,
    "approvalRatePct":  100.0,
    "sla":  { "breachedTickets":  1, "complianceRatePct":  0.0 }
}
```

手工复核：1 单 P1 待审批未闭环，超 1 分钟解决时限 → SLA 达成率 (1-1)/1=0%；人工升级率 100%（被 SLA 拉进人工池）。此时仍可正常审批结单（升级只拉人不改状态）；人工池 `claim/resolve` 处理后工单转 CLOSED。

路由：`triage 节点 → SlaPriorityRules 推导 priority 落 ticket.priority → SlaMonitor(@Scheduled) 扫未闭环+未留痕工单 → 双计时器判定 → breach(留痕 + 入池 + 审计 + 加急)`。

**策略化与暂停计时**（阶段 3.1）：时限不再只能改配置文件，支持按「租户 + 优先级」覆盖（`sla_policy` 表，`scopeKey='*'` 为全局默认；解析顺序 租户 → 全局 → `application.yml`）。运营接口：

```bash
# 维护策略(需 SLA_MANAGE,ADMIN;时限单位分钟,必须为正)
PUT /api/sla/policies/P1
{"scopeKey":"cust-001","responseMinutes":5,"resolveMinutes":30,"enabled":true}

# 等待客户补充/第三方处理时暂停计时,恢复后累计暂停时长,巡检不计入超时
POST /api/sla/tickets/{ticketId}/pause
POST /api/sla/tickets/{ticketId}/resume
```

暂停/恢复均为条件更新（重复暂停/恢复返回 409），多实例下不会重复累加；暂停前已超时的单仍按超时处置，不因暂停洗白。

### 剧本 6：工单多轮对话——PENDING 单基于上下文续跑，客户无需重复背景

真实客服场景里客户很少一次说清诉求。多轮对话（阶段 4）允许客户在同一工单下追问：对话历史（`ticket_message` 表）注入图状态，分诊/诊断/问答/回复各 Agent 均能看到此前沟通，按**最新上下文从头重跑**——客户上轮说"连不上"，本轮改口"其实是安全组没放行 443"，系统按本轮诉求改道（不再卡在上一轮的重启审批断点）。

第 1 轮：提交故障单，诊断出需审批的重启动作 → 中断在审批前，系统回复草稿作为首次答复入线程：

```bash
curl.exe -s --noproxy "*" -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@round1.json"
# round1.json: {"message":"我的ECS实例连不上了,ssh 都登不上"}
```

```json
{
    "ticketId":  "TMW1IC0QD1",
    "status":  "PENDING_APPROVAL",
    "replyDraft":  "您好,关于实例 i-abc123 无法连接的问题:经诊断,实例操作系统疑似夯死导致远程连接无响应。重启实例属于变更操作,已提交人工审批,审批通过后将立即执行并同步结果;若处理后仍无法连接,我们将升级人工进一步排查系统盘与内核日志。给您带来不便敬请谅解。",
    "finalReply":  null,
    "pendingAction":  "restartInstance:i-abc123"
}
```

第 2 轮：客户追问改口 → 先清旧 checkpoint（reply 语义是"从头重跑"而非"续跑旧断点"），再把对话历史注入图状态重新评估 → 本轮命中免审批的安全组放行动作，直执+基线验证后结单：

```bash
curl.exe -s --noproxy "*" -X POST http://localhost:8080/api/tickets/TMW1IC0QD1/reply -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" --data-binary "@round2.json"
# round2.json: {"message":"其实是安全组没放行443端口,帮我开一下"}
```

```json
{
    "ticketId":  "TMW1IC0QD1",
    "status":  "CLOSED",
    "replyDraft":  "您好,关于 443 端口访问失败的问题:经诊断,安全组 sg-demo 入方向未放行 TCP 443。……",
    "finalReply":  "您好,关于 443 端口访问失败的问题:……\n\n处理结果:提交:已向安全组 sg-demo 添加规则:放行 TCP 443 | 验证:外部探测 localhost:63560 连通成功(第2次尝试,观测到本次新规则版本 0→1)",
    "pendingAction":  "authorizeSecurityGroup:sg-demo:port=443",
    "rounds":  4
}
```

关键点：第 2 轮的 finalReply 是围绕**本轮**安全组诉求（含真实执行与验证结果），而不是沿用上轮的"重启实例"话术——对话历史只是上下文参考，最新诉求优先。

全程线程可回看（客户/系统消息按序交替，租户隔离）：

```bash
curl.exe -s --noproxy "*" http://localhost:8080/api/tickets/TMW1IC0QD1/messages -H "X-API-Key: ak-demo-cust-001"
```

```json
{
    "ticketId":  "TMW1IC0QD1",
    "ticketStatus":  "CLOSED",
    "count":  4,
    "messages":  [
        { "role":  "USER",  "content":  "我的ECS实例连不上了,ssh 都登不上", "createdAt":  "2026-11-04T02:38:25.025272Z" },
        { "role":  "AGENT", "content":  "您好,关于实例 i-abc123 无法连接的问题:……已提交人工审批……", "createdAt":  "2026-11-04T02:38:25.163847Z" },
        { "role":  "USER",  "content":  "其实是安全组没放行443端口,帮我开一下", "createdAt":  "2026-11-04T02:38:37.539320Z" },
        { "role":  "AGENT", "content":  "您好,关于 443 端口访问失败的问题:……验证:外部探测 localhost:63560 连通成功(第2次尝试,观测到本次新规则版本 0→1)", "createdAt":  "2026-11-04T02:38:39.637163Z" }
    ]
}
```

状态约束：`CLOSED` 已结单拒绝追问（HTTP 409，如需继续请重新提交）；`ESCALATED` 已转人工的单，追问只入线程供专员查看，AI 不再介入（返回 note 说明）；空消息 400；跨客户 reply/messages 一律 404。审计侧第 2 轮完整留痕：`authorizeSecurityGroup`（免审批）→ `:BASELINE`（ruleVersion=0）→ `:VERIFY`（观测到本次新规则版本 0→1）→ 异步质检 PASS。

路由：`reply 接口(归属校验/CLOSED 409/ESCALATED 只记录) → 清旧 checkpoint → 对话历史注入 CONVERSATION_HISTORY → 图从头重跑 → 终稿/草稿落线程`。

阶段 4.1 加固（与剧本 6 同一链路，`mvn test` 225 用例全绿）：

- **并发串行化（O1，已由 O8 受理闸门取代）**：初版 reply 按 ticketId 进程内加锁（`TicketLockRegistry` 引用计数）把「读状态 → 判重 → 清断点 → invoke → 落库收尾」整段串行化；O8 异步化后改为 `transitionStatusIf` 单条原子条件 UPDATE（`TicketRepository`），状态闸门即互斥语义——同单并发受理只有一个赢家，天然多实例安全，进程内锁类已删除。
- **入口幂等（O7）**：`reply` 请求体支持可选 `requestId`（如 `{"message":"...","requestId":"req-001"}`）；同一工单重复提交同号返回 `{"duplicated":true,...}`，不重复落消息、不重复跑图；`ticket_message(ticket_id, client_msg_id)` 唯一约束做多实例兜底。
- **审批作废留痕（O3）**：`PENDING_APPROVAL` 单被追问时，先读旧 `PENDING_ACTION` 并写审计 `approval-invalidated`，再清断点重跑；审批人手里的旧链接失效可追溯。
- **短事务 + 失败补偿（O4）**：`TicketRoundService.beginRound/completeRound` 把「消息 + 状态」收敛为短事务；`graph.invoke` 始终在事务外（云调用 + 退避轮询不占 DB 连接）。图异常时补系统说明 + 转人工 + `reply-failed` 审计，客户消息保留作证据，不再出现"有追问、无答复"。
- **转录按行截断（O5）**：6000 字符预算按整行从尾部累加，不再切半行；仅单行超预算时截断该行并加 `…`。
- **检索带上文（O6）**：诊断/问答检索 query = 历史尾部 300 字 + 本轮原文，模糊追问（"那怎么办"）仍能召回此前的实例、端口、错误码。
- **人工完结回线程（O2）**：`HumanTicketPool.resolve` 把专员答复（或默认结单说明）补成线程末条 AGENT 消息，客户侧线程闭环。
- **异步受理（O8，已实现）**：submit/reply/approve 受理即返回 `202`（响应体含 `accepted:true` 与 `poll`/`events` 地址，`Location` 头指向轮询端点），图执行移入独立线程池（`dolphin.async.pool-size`），状态机增加 `PROCESSING` 在途态；客户端轮询 `GET /{id}/status`（`done=true` 即本轮有结论）或订阅 `GET /{id}/events`（SSE：连接即推状态快照，本轮完成推 result 事件后关闭）。同单并发由受理闸门原子 UPDATE 串行化（取代 O1 进程内锁，多实例安全）；上一轮 PROCESSING 中拒绝新追问（409）；受理队列满返回 503 并转人工；PROCESSING 卡死由 SLA 响应计时器超时补偿。

### 剧本 7：IM 卡片审批——审批动作搬进 IM（回调入口 + 钉钉参考实现）

场景：审批人不在工单页点「批准」，而是在钉钉里点卡片按钮。平台回调打 `POST /api/im/callback/{platform}`，
适配器验签 → 翻译成标准审批指令 → 幂等落库 → 状态闸门 → 决策落库 → `enqueueApprovalResume`。
**审批决策与图续跑完全复用既有通路**，没有第二条审批通路。

入口默认关闭：三个凭证留空 = 整条回调链路不生效（不引额外 `enabled` 开关——「没配」与「配错」走同一条可观测失败路径）。

```bash
mvn -o spring-boot:run -Dspring-boot.run.profiles=offline \
  -Dspring-boot.run.arguments="--server.port=39999 \
    --dolphin.im.callback.dingtalk.token=demo-im-token \
    --dolphin.im.callback.dingtalk.aes-key=abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG \
    --dolphin.im.callback.dingtalk.receive-id=demo-receive-id"

BASE_URL=http://localhost:39999 API_KEY=ak-demo-cust-001 \
IM_TOKEN=demo-im-token IM_AES_KEY=abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG IM_RECEIVE_ID=demo-receive-id \
bash demo/walkthrough.sh        # 第八幕即本节剧本（八幕全通，0 次「等待状态超时」）
```

真实输出（offline profile 本地实测）：

```text
==== 第八幕 IM 卡片审批:回调驱动 HITL(验签 → 幂等 → 闸门 → 决策落库 → resume) ====
  ticketId=TMWYFSGN77(回调前卡在待审批,等 IM 侧的审批动作)
  status=PENDING_APPROVAL
  8.1 合法签名回调(EventId=evt-im-1795751017 是幂等键,平台重投必带同一个):
    HTTP 200 · X-Dolphin-Callback-Result: ACCEPTED
    应答体(钉钉要加密应答,回明文会被判失败并重投): {"msg_signature":"85d34cf7…","time":"1795…
    回调已受理 → resume 图执行,等结单:
  status=CLOSED
  8.2 同 EventId 重投(平台重投是常态,幂等层须回放首次结论):
    HTTP 200 · X-Dolphin-Callback-Result: REPLAYED
  8.3 篡改签名(验签失败 → 400,状态与决策都不动):
    HTTP 400 · {"error":"回调验签失败(凭证不匹配或报文被篡改)"}
    工单状态(回调被拒,应仍为终态): CLOSED
```

时间线（`GET /api/tickets/{id}/timeline`）能看出这次续跑是回调驱动的——`approval` 节点读到的正是 IM 侧落下的决策：

```text
{"action":"im-approval-callback","summary":"approved:approver-demo via dingtalk"}
{"action":"graph:approval:enter","summary":"decision=已记录"}
{"action":"graph:approval:exit","summary":"approved=true cost=5ms"}
{"action":"restartInstance:APPROVAL-TOKEN","summary":"令牌校验通过(动作=restartInstance,剩余有效期=599s) target=i-abc123"}
{"action":"restartInstance:VERIFY","summary":"通过:第3次轮询观测到本次重启(序号 3→4)后状态 RUNNING,耗时 5s"}
{"action":"graph:followup:exit","summary":"finalStatus=CLOSED replyChars=213 cost=4ms"}
decisions=[{"approved":true,"approver":"approver-demo","reason":"演示:IM 卡片审批"}]
nodePath=[triage, diagnosis, reply, approval, execute, followup]
```

未配凭证时入口自动关闭（红线取证，本地实测）：

```text
$ curl -i -X POST "http://localhost:39999/api/im/callback/dingtalk?$QUERY" -H 'Content-Type: application/json' --data-binary "$BODY"
HTTP/1.1 400
{"error":"钉钉回调未配置(token/aes-key 为空,入口默认关闭)"}
```

演示报文用生产同一份 `DingTalkCrypto` 生成，避免演示脚本另写一套加解密而漂移：

```bash
java -cp target/classes demo/GenDingTalkCallback.java <token> <aesKey> <receiveId> <ticketId> <eventId> approve|reject [approver]
# 第 1 行 = query(timestamp/nonce/msg_signature)，第 2 行 = body {"encrypt":"..."}
```

设计取舍：

| 决策点 | 取舍 | 原因 |
|---|---|---|
| 入口开关 | 凭证留空 = 关闭，**不加** `enabled` 开关 | 「没配」与「配错」同一失败路径，不留「配置写错但入口悄悄开着」的灰区 |
| 平台适配 | `ImCallbackAdapter` 接口 + `DingTalkCallbackAdapter` 参考实现，Bean 常驻 | 换平台只换适配器；凭证缺失由适配器自己拒绝并回 400（可观测） |
| 验签/加解密 | 自实现 `SHA1(token,timestamp,nonce,encrypt)` + AES-256-CBC，**零第三方 SDK** | 零新增依赖；应答也必须加密（回明文会被平台判失败并重投） |
| 幂等 | `im_callback_record(platform, callback_id)` 复合主键，重投回放首次结论 | 平台重投是常态；并发由主键唯一性裁决（吞唯一约束冲突） |
| 与主流程的关系 | 落决策 + `TicketGraphRunner.enqueueApprovalResume` | 复用既有唯一续跑入口，不新增第二条审批通路（主流程零改动） |
| 审批挂起通知 | `@TransactionalEventListener(AFTER_COMMIT)` + `NotifySender` | 未配通知通道时降级为审计留痕，不阻塞主流程 |

> ⚠️ 边界声明：**未用真机沙箱对通**——签名/加解密以本地向量交叉验证（`DingTalkCryptoTest` 10 例）；
> 「卡片」为审批通知消息语义（markdown 通知 + 平台 ActionCard 回调报文解析），不引入平台 SDK；
> 真机部署需把公网回调地址指向部署机，工单号承载在 `outTrackId` 前缀 `dolphin-approval:`。

### offline 模式做了什么

- **ChatModel 桩**（`com.dolphin.ticket.offline.ScriptedChatModel`，`@Profile("offline") + @Primary`）：在最底层替换模型输出，按系统提示词特征识别分诊/诊断/问答/回复四类 Agent 调用并返回脚本化文本；真实的 ChatClient 流式 API、graph 编排、审批中断/resume、动作执行器管线全部原样走通。
- **EmbeddingModel 桩**（`HashEmbeddingModel`）：文本 hash 派生确定性 64 维单位向量，SimpleVectorStore 的写入/检索完全离线。
- **profile 隔离**（`OfflineModelConfig` + `application-offline.yml`）：`application-offline.yml` 仅为兜底覆盖 `spring.ai.openai` 的 `api-key`/`base-url` 占位符解析，桩 Bean 只在 offline profile 下注册。
- **切换真实模型**：不激活 offline profile，配置 `DOLPHIN_API_KEY`（及可选 `DOLPHIN_BASE_URL`/`DOLPHIN_MODEL`）环境变量即可，业务代码零改动。
- **结果验证基线（受理≠完成）**：写操作提交前由 `ResultVerifier.capture` 采样基线（实例重启序号 / 安全组规则版本 / 退款旧流水号），提交后必须观测到基线之后的变化才判通过；只看"变更前旧 RUNNING、旧规则、旧流水"不会误判成功。审计可见 `:BASELINE` 与 `:VERIFY` 两条留痕，例如：
  ```text
  [AUDIT] action=restartInstance:BASELINE params=restartGeneration=0 ruleVersion=0 refundSerial=无 target=i-abc123
  [AUDIT] action=restartInstance:VERIFY params=通过:第3次轮询观测到本次重启(序号 0→1)后状态 RUNNING,耗时 5s
  ```

~~已知限制：CompiledGraph 单例共享模板 state 的串扰~~ 已在 **P0 根治**（每请求编译 + DB checkpoint，`submit` 清残值补丁已删除），见下方 [P0 章节](#p0-持久化--并发根治状态全落库--单例图串扰根治)。

## P0 持久化 + 并发根治（状态全落库 + 单例图串扰根治）

### 状态全落库（默认 H2 文件，零外部依赖）

所有原内存态 store 改为 JPA 落库，store 对外接口不变、调用方零改动。默认数据源 `jdbc:h2:file:./data/dolphin`（`data/` 已加入 `.gitignore`），表清单：

| 表 | 内容 |
|---|---|
| `ticket` | 工单台账 |
| `approval_decision` | 审批决策（留痕不清行，撤销仅置空 token） |
| `action_idempotency` | 写操作幂等（idem_key=`ticketId|action|target`） |
| `approval_token_nonce` | 令牌 nonce（唯一约束防重放，并发安全；`purge` 按过期时间删） |
| `human_task` | 人工工单池 |
| `graph_checkpoint` | 图执行快照（`node_id` + `next_node`，resume 从 `next_node` 续跑） |
| `alert_event` / `alert_diagnosis` / `audit_log` | 告警事件（按指纹 upsert）/ 诊断记录 / 审计日志 |

配套持久化：

- **向量库文件**（`dolphin.rag.vector-store-path`，默认 `./data/vector-store.json`）：ingest 后落盘、启动时加载，重启不重新调用 Embedding API；文件已存在则跳过种子灌入。
- **Checkpoint 落库**：`DbCheckpointSaver` 按 `threadId=工单号` 单行 upsert，重启后全新实例读同一库即可续跑（`JdbcCheckpointSaverTest` 验证往返/覆盖/重启语义）。

### 并发串扰根治

~~CompiledGraph 单例共享模板 state~~ → `TicketGraphCompiler` **每请求编译独立图**（CompileConfig 含 DB saver + approval 中断点），checkpoint 按工单号天然隔离；`submit` 的"清残值"与 `approve` 的"回灌"补丁已删除，invoke 输入只传 `TICKET_ID` + `RAW_MESSAGE`。并发回归 `TicketGraphConcurrencyTest`：双工单同时提交进审批中断 + 同时审批 resume，终态/回复/审批决策互不串扰。

### 重启验收剧本（offline，全程无外部依赖）

```bash
# 1. offline 启动后提交"重启"工单 → 诊断给出 restartInstance 建议 → 图在 approval 前中断
curl -X POST http://localhost:8080/api/tickets/submit -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" \
     -d '{"message":"ECS 服务器 i-abc123 连不上了,请帮我重启实例恢复"}'
# → {"ticketId":"T...","status":"PENDING_APPROVAL",...}   记下 ticketId

# 2. 直接杀掉进程，重新启动（offline 模式同落库 ./data/dolphin）

# 3. 审批续跑：从 DB checkpoint 水合图状态，批准后自动走完 重启→验证→结单
curl -X POST http://localhost:8080/api/tickets/{ticketId}/approve -H "X-API-Key: ak-demo-cust-001" -H "Content-Type: application/json" \
     -d '{"approved":true,"approver":"ops","reason":"重启验收"}'
# → status:CLOSED，finalReply 含"已向云平台提交实例 i-abc123 … 处理结果"
```

重启后台账、幂等键、审批决策、审计日志均在 H2 文件中完好，续跑不重复执行写操作（幂等键拦截）。

### MySQL profile

生产切换：`-Dspring.profiles.active=mysql`，数据源从环境变量读取（业务代码零改动）：

```bash
DOLPHIN_DB_HOST=rds-xxx.mysql.rds.aliyuncs.com \
DOLPHIN_DB_NAME=dolphin \
DOLPHIN_DB_USER=dolphin \
DOLPHIN_DB_PASSWORD=*** \
java -jar dolphin.jar --spring.profiles.active=mysql
```

schema 管理已切 Flyway（见下节）；mysql profile 因基线为 H2 方言，暂由 `ddl-auto: update` 建表。

## Schema 管理（Flyway 版本化迁移 + CI）

演示期 `ddl-auto: update` 够用，但它本质是"每次启动静默改表"——改了什么、线上本地是否一致、能否回滚，全都不可审计。现在 schema 交给 Flyway 版本化迁移，Hibernate 退为 `validate` 只读校验，漂移即启动失败（可控失败优于静默漂移）。

- **V1 基线**（`src/main/resources/db/migration/V1__baseline.sql`）：11 张表全量 DDL。没有手写类型映射，而是从真实 H2 库 `SCRIPT NODATA` 导出后仅规范化约束名——`validate` 会逐列比对（`Instant → timestamp(6) with time zone`、`@Lob → clob`），手写映射必然漂移，导出保证与 Hibernate 6 映射严格一致。
- **存量库兼容**：`baseline-on-migrate: true` + `baseline-version: 1`——`./data` 旧文件库（ddl-auto 时代建表、无迁移历史）首次启动自动打基线跳过 V1；全新库（测试/新环境）正常执行 V1。空库迁移、完整上下文、存量库 baseline 三条路径均已测试验证。
- **增量变更**：实体加字段 / 加新表 → 新增 `V2__xxx.sql` → 启动自动迁移并校验。当前已到 `V4`：V2 回调幂等表 `im_callback_record`、V3 会话粘性表 `session_context`、V4 任务留痕表 `ticket_task`。
- **MySQL profile 暂不启用**：V1 为 H2 方言，真接 MySQL 时另立迁移系列；此前 mysql profile 保持 `ddl-auto: update` + `flyway.enabled: false`。

CI（`.github/workflows/ci.yml`）：push / PR 到 main 自动跑全量 `mvn test`（temurin 21 + Maven 缓存）。测试全部离线自洽（H2 内存库 + dummy key），CI 无需配置任何密钥。

## 架构规则门禁（D6）

分层约定如果只写在文档里，迟早会漂移。`demo/check-arch.ps1` 把包级/模块级依赖规则做成一条可执行、可失败的检查：**零第三方依赖**（本机离线 `.m2` 无 ArchUnit，不为此新增依赖），扫描 `src/main/java` 的 `package` / `import`，退出码 `0=绿 / 1=红 / 2=环境错误`。

```bash
# Windows
powershell.exe -NoProfile -ExecutionPolicy Bypass -File demo/check-arch.ps1
# 跨平台（GitHub Actions ubuntu runner 自带 pwsh）
pwsh -NoProfile -File demo/check-arch.ps1
```

规则集（`demo/check-arch.ps1` 顶部集中定义）：

| 规则 | 约束 |
|---|---|
| R1 | Controller 不得直接 import `*repo*`（必须经 service） |
| R2 | `repo` 包不得反向依赖 service/api/orchestration/agent/web/capability/router |
| R3 | `agent` 包不得直接依赖 repo/service/api/web（只能经 tool/action） |
| R4 | `offline` 桩不得被业务包 import |
| R5 | `src/main` 不得 import `com.dolphin.test` |
| R6 | `infra` 不得依赖 service/api/orchestration |
| R7 | `@Entity` 必须落在 `*repo*` 包 |
| R8 | `@RestController` 必须以 `Controller` 结尾且不在 service/repo 包 |
| R9 | 模块级依赖不得出现**新增**环 |
| R10 | 配置类必须以 `Config` / `Properties` 结尾 |

**基线策略**：存量例外显式登记（当前 3 条 Controller→repo import、2 个 repo 包外的 `@Entity`、13 条既有循环边），存量不阻塞、**新增即红**。验证方式：临时注入一个 Controller 直连 repo 或一对新循环包，脚本退出码变为 1 并打印 `文件:行` 与规则号；撤销后恢复 0。

> CI 接入：在 `.github/workflows/ci.yml` 的 `mvn test` 之后追加 `pwsh -NoProfile -File demo/check-arch.ps1` 即可；本仓库当前 CI 尚未包含该步骤。

## P1 功能补全（告警闭环 / RAG 拼接 / 异步质检 / 人工池）

### 告警自动诊断闭环（M2）

告警链路从"接收-去重-留痕"补全为 **告警受理 → alert_task 匹配 → Agent 诊断 → 钉钉通知**：

- **匹配**（`AlertTaskMatcher` + `dolphin.alert.tasks` 配置）：按 `alertname`（+可选 labels 子集）命中任务，`context-template` 中的 `{uid}`/`{model}` 等占位符由告警 labels 渲染，缺失渲染为 `?`。默认配置对接 `deploy/prometheus/alert-rules.yml` 的 `ModelHttp5xxRateHigh`/`ModelThrottled` 两条规则。
- **诊断**：直调 `DiagnosisAgent`（不走工单图，规避单例 CompiledGraph 串扰风险），在 `alert-diagnosis` 守护线程池异步执行，webhook 立即返回受理计数。
- **通知**（`DingTalkNotifier`）：配置 `DOLPHIN_DINGTALK_WEBHOOK_URL`/`DOLPHIN_DINGTALK_SECRET`（加签）即真实推送 markdown；**未配置自动降级为审计日志**，offline 演示无需任何外部依赖。诊断中的动作建议在通知里显式标注"仅供人工决策"，告警侧不自动执行写操作。
- **查看**：`GET /api/alert/diagnoses?limit=20` 返回诊断记录（报告/动作建议/通知结果），`GET /api/alert/events` 查看受理的告警事件。

手动触发一条告警诊断（无需 Prometheus 栈）：

```bash
curl -X POST http://localhost:8080/api/alert/webhook -H "Content-Type: application/json" -d '{
  "alerts": [{"status":"firing","labels":{"alertname":"ModelHttp5xxRateHigh","uid":"u-demo","model":"qwen-plus","severity":"critical"},"annotations":{"summary":"模型 5xx 错误率突增"}}]}'
# → {"accepted":1,"diagnosisScheduled":1,...}  随后 GET /api/alert/diagnoses 查看诊断结论
```

### 咨询问答接入 RAG 检索

`kbAnswer` 节点检索的知识片段（`[n] [知识#articleId vN 标题] 内容`）拼入 user 消息喂给模型，与 `RagQaHandler` 同约定：召回为空显式标注"知识库暂无召回内容"；提示词要求片段已覆盖的严格按片段作答、未覆盖才用产品知识补充，抑制幻觉。检索按租户 + ACL 过滤，只有已发布版本可召回；`RagQaHandler` 在拼 prompt 前先过质量闸门，资料不足直接收敛为"建议转人工"，答案末尾按 URL/文章去重追加「参考文档」。

### 知识库生命周期（摄取 → 清洗 → 分块 → 审核 → 向量化 → 检索）

数据库是知识主数据源，向量库只是已发布版本的派生索引。完整链路：

```text
粘贴/上传(.txt/.md/.pdf/.docx/图片)/URL → 解析(文本层,扫描件/图片走 OCR) → 清洗(PII/密钥) → 去重 → 标题感知分块
  → 草稿 → 提交审核 → 发布(向量化+索引) → 检索(租户+ACL) → 归档(删索引)
```

**摄取（异步任务）**

```bash
# 粘贴文本/Markdown(需 KNOWLEDGE_INGEST:AGENT/ADMIN)
POST /api/knowledge/sources/text
{"title":"ECS 重置密码","content":"# 步骤\n...","visibility":"TENANT","tenantId":"cust-001"}
# → 202 {"id":"job-...","status":"RUNNING","stage":"RECEIVED",...}

# 上传 .txt/.md/.pdf/.docx/图片 png|jpg|jpeg|bmp|webp|tiff(文本自动识别 UTF-8/GBK/GB18030)
POST /api/knowledge/sources/upload   (multipart: file, title, visibility, tenantId)

# 抓取 URL 并提取 HTML 正文(标题优先级:调用方 title > 页面 title/h1 > URL)
POST /api/knowledge/sources/url
{"url":"https://example.com/doc","title":"可选标题","visibility":"TENANT","tenantId":"cust-001"}

GET  /api/knowledge/jobs/{jobId}     # 轮询:stage/progress/error/articleId
POST /api/knowledge/jobs/{jobId}/retry
```

流水线阶段：`PARSING → CLEANING → CHUNKING → READY`；失败保留阶段与原因。解析按扩展名/MIME 分发：文本/Markdown 走 `TextDecoder`（BOM → 严格 UTF-8 → GB18030 回退），PDF 优先 PDFBox 文本层抽取（整篇无文本才按页渲染走 OCR），图片直接走 OCR；OCR 通过 `OcrEngine` SPI 可插拔（`HttpOcrEngine` 调 OpenAI 兼容多模态接口，`dolphin.knowledge.ocr.*`，默认关闭，未配置时图片/扫描件明确拒绝），Word `.docx` 走 POI 段落 + 表格抽取（表格转 `单元格 | 单元格`），HTML 走 Jsoup 正文提取（去导航/脚本/页脚，保留标题/列表/代码块/表格）。URL 抓取用 JDK `HttpClient` 手动处理重定向并限制体积/超时，重定向目标再次过 SSRF 校验；默认拒绝回环/私网/链路本地/CGNAT/云元数据地址（`dolphin.knowledge.url-fetch.block-private-networks`，测试/内网演示可显式关闭）。来源标题随来源落库，摄取完成后作为草稿标题。二进制/控制字符比例超阈值直接拒绝，避免改后缀的二进制文件"看起来入库成功"。清洗做 HTML 去标签、零宽字符/NBSP 归一、空白归一、Markdown 去装饰、PII 掩码；命中 API Key/Token/密码模式整篇拒绝；清洗后过短/超长/分块超限明确失败。分块识别 Markdown 代码围栏，代码块里的 `# 注释` 不会被误判为标题。去重按「租户 + SHA-256」，重复内容直接返回已有文章。

**生命周期与权限**

```bash
GET  /api/knowledge/articles?status=&category=&q=     # KNOWLEDGE_READ
GET  /api/knowledge/articles/{id}                     # 读者看发布版本,作者/审核人看工作版本
POST /api/knowledge/articles                          # KNOWLEDGE_INGEST 建草稿
PUT  /api/knowledge/articles/{id}                     # KNOWLEDGE_INGEST 编辑(生成新版本)
POST /api/knowledge/articles/{id}/submit              # KNOWLEDGE_INGEST
POST /api/knowledge/articles/{id}/approve             # KNOWLEDGE_REVIEW 发布
POST /api/knowledge/articles/{id}/reject              # KNOWLEDGE_REVIEW
POST /api/knowledge/articles/{id}/archive|restore     # KNOWLEDGE_MANAGE
PUT  /api/knowledge/articles/{id}/acl                 # KNOWLEDGE_MANAGE
POST /api/knowledge/articles/{id}/feedback            # KNOWLEDGE_READ
GET  /api/knowledge/stats                             # 状态分布/有用率/低有用率待复核
POST /api/knowledge/admin/reindex                     # KNOWLEDGE_MANAGE 全量重建
GET  /api/knowledge/admin/index-consistency           # KNOWLEDGE_MANAGE 索引一致性只读巡检
POST /api/knowledge/admin/index-consistency/repair    # KNOWLEDGE_MANAGE 巡检并修复
GET  /api/knowledge/admin/review-due                  # KNOWLEDGE_MANAGE 待审超时/复审到期清单
POST /api/knowledge/articles/{id}/refresh-review      # KNOWLEDGE_MANAGE 复审确认并顺延
GET  /api/knowledge/admin/gaps?days=7&limit=20        # KNOWLEDGE_MANAGE 知识缺口排行
```

- **ACL**：`GLOBAL`(全员) / `TENANT`(同租户) / `RESTRICTED`(同租户或内部运营 + 角色/用户/团队命中)；检索先过滤再拼 prompt。
- **改版**：已发布文章编辑生成新版本，`publishedVersion` 不变，旧版本继续可检索；新版本审核通过后原子切换并删除旧索引。
- **归档**：立即删除索引，检索不可见。
- **工单沉淀**：结单结论只生成 `source=TICKET` 草稿，审核通过才发布（`dolphin.knowledge.auto-draft-from-tickets` 可关）。
- **反馈**：`helpful` + comment，按文章聚合有用率；低有用率进入待复核列表。

**在线检索质量工程**

检索不是"向量 topK 直接拼 prompt"，而是五段式：

```text
向量召回 + 关键词召回(kb_chunk LIKE, ASCII 词 + 中文 bigram)
  → RRF 融合(按排名而非分数量纲)
  → rerank(默认 no-op,可插拔)
  → publishedVersion + 租户 + ACL 过滤(按文章去重)
  → 质量闸门(最高相关度 < 阈值 → 资料不足) → 编号引用 + 参考文档
```

- **混合召回**：`KeywordKnowledgeSearcher` 补足产品名/错误码/专有名词；关键词查询在 SQL 层只扫「已发布文章的当前发布版本」（join `kb_article`），并下推租户/全局条件（客户只扫 GLOBAL + 本租户；系统视角只扫 GLOBAL），草稿/历史版本/跨租户内容不进入候选集；向量召回同时用 metadata filter 做同样的前置过滤。两路结果用 `ReciprocalRankFusion`（k=60）融合，同一 chunk 在多路靠前时分数更高。注意：**RESTRICTED 的角色/用户/团队 ACL 仍是召回后的行级裁决**，前置过滤只缩小候选集，不替代 ACL。
- **rerank**：`RerankService` 抽象；开启且配置 Key 时走 `DashScopeRerankService`（百炼 `qwen3-rerank` / `gte-rerank-v2`，JDK HttpClient 直调，topN + 最低相关度过滤），否则 `NoOpRerankService`。调用失败/超时/未配 Key 一律降级为 RRF 原顺序，不阻断检索；rerank 分参与质量闸门与最终排序。
- **质量闸门**：`KnowledgeQualityGate` 取最高相关度（向量相似度与关键词命中率的较大值）并做条数加成；低于 `dolphin.knowledge.retrieval.quality-min-confidence` 时明确告知资料不足，避免弱相关片段诱发幻觉。
- **引用后处理**：`CitationPostProcessor` 把模型输出的 `<cite:doc_N>` 渲染为 `<sup>[n]</sup>`，编号按文章去重；最终帧只列**实际被引用**的文章，模型未输出 cite 标签时退回列出全部召回文章；流式非最终帧会截断末尾不完整的 `<cite:` 片段，避免半截标签。已有「参考文档」章节不重复追加。`KnowledgeHit` 带 `chunkId/chunkIndex`，上下文与参考文档定位到具体片段（`kb-xxx#chunk-2`），检索 API 也直接返回该定位信息，前端可据此高亮对应 chunk；字符偏移未落库，暂不提供精确到字符的 range。
- **指标**：`dolphin.knowledge.retrieval.latency/recalled/filtered/requests`，按 channel（vector/keyword/rerank/total）与过滤原因（version/tenant/acl）分标签；rerank 另记 `dolphin.knowledge.retrieval.rerank{outcome=success|fallback|empty}`，反馈加权记 `dolphin.knowledge.retrieval.feedback{outcome=adjusted}`。
- **反馈回流排序**：`KnowledgeFeedbackRanker` 批量聚合候选文章的有用率，用贝叶斯平滑 `(helpful + priorWeight×priorRate)/(samples+priorWeight)` 得到排序因子，夹在 `[minFactor, maxFactor]`；样本低于 `feedback-min-samples` 不参与。因子只小幅调整「rerank 分（未启用时用 RRF 分）× 因子」的顺序，**不改变质量闸门**，避免一条差评让文章直接沉底。
- **评测集**：`src/test/resources/knowledge/eval-set.jsonl` 20 条「问题 → 期望文章」，`KnowledgeRetrievalEvalTest` 计算 recall@3，阈值 0.80 防退化。

启用真实 rerank（百炼 DashScope）：

```bash
DOLPHIN_KNOWLEDGE_RERANK_ENABLED=true \
DOLPHIN_RERANK_API_KEY=<DashScope Key> \
DOLPHIN_KNOWLEDGE_RERANK_MODEL=qwen3-rerank \
DOLPHIN_KNOWLEDGE_RERANK_MIN_SCORE=0.1
```

**审核时效与内容复审**

- 提交审核后立即通知审核人（`knowledge.governance.notify-on-submit`，走既有通知通道；未配 webhook 时降级为日志）；发布/驳回也发通知，通知在事务提交后触发，回滚不误发。
- 发布时写入 `next_review_at = now + review-interval`（默认 90 天）；到期后治理巡检提醒，`POST /articles/{id}/refresh-review` 顺延到下一个周期。
- 待审超过 `review-sla`（默认 24h）也会进入治理清单并提醒。
- 同一文章在 `remind-interval`（默认 24h）内只提醒一次（持久化 `review_reminded_at`），避免巡检反复轰炸；**不自动归档**，下架仍需人工确认。
- 定时巡检默认每小时，配置 `dolphin.knowledge.governance.*`；指标 `dolphin.knowledge.governance.reminders{kind=PENDING_REVIEW_OVERDUE|CONTENT_REVIEW_DUE}`。

**知识缺口分析**

- 检索链路只记录「没解决」的查询：无召回（`NO_RECALL`）或质量闸门判定低置信（`LOW_CONFIDENCE`），正常问答不落库。
- 留痕表 `kb_gap_query` 保存查询文本（截断到 `max-query-chars`）、租户、来源、候选数、最高分、质量原因；写入用 `REQUIRES_NEW` 隔离，留痕失败不影响检索。
- 聚合接口 `GET /api/knowledge/admin/gaps` 按 query 返回出现次数、平均最高分、最近出现时间、涉及租户数，用于反推应补的知识主题。
- 保留期 `retention-days`（默认 180 天），每天 cron 清理；指标 `dolphin.knowledge.gap.recorded{outcome}`。

**索引一致性巡检**

数据库是权威，向量库是派生索引；发布中途失败、快照损坏、embedding 模型切换都会造成漂移。`KnowledgeIndexConsistencyService` 以 `kb_chunk` 台账对账向量库实际 ID：

- **缺失向量**：已发布版本的 chunk 不在向量库 → 重索引该文章；
- **孤儿向量**：向量库存在台账中没有的 ID（改版/归档删除失败）→ 按 ID 精确删除；
- **未标记台账**：chunk 已写入但 `indexed_at` 为空 → 重索引并补标记；
- **模型不一致**：台账 `embedding_model` 与当前配置不同 → 重索引（换模型后旧向量不可用）；
- **残留版本**：非当前发布版本仍留有已索引台账 → 删除对应版本。

默认每小时巡检一次并自动修复（`dolphin.knowledge.consistency.*`），也可手动走只读/修复接口。指标：`dolphin.knowledge.index.missing/orphan/unindexed/model_mismatch/stale_ledger` 与 `dolphin.knowledge.index.repairs{type=reindex|orphan}`。修复是幂等的（按 chunkId 覆盖写、按 ID 精确删），结构性问题（发布版本记录缺失/无 chunk）只报告不猜测修复。

> 边界：支持文本/Markdown 粘贴、.txt/.md/.pdf/.docx/图片上传与 http/https URL 抓取；扫描件/图片 OCR 走可插拔 `OcrEngine`（默认关闭；`HttpOcrEngine` 为 OpenAI 兼容多模态协议，`model` 必须是支持图片的模型——内网网关的 `auto` 可能路由到纯文本模型，需部署方确认）；不支持旧版 .doc；SSRF 防护是抓取前解析校验，仍存在 DNS rebinding 窗口（生产应固定解析结果或走统一出口代理）；发布/归档在事务内只落 `kb_index_outbox`，提交后尽力写入向量并按 `dolphin.knowledge.outbox.*` 异步重试（失败不再回滚发布、滞留行可回收、达上限置 FAILED 留痕），一致性巡检继续兜底；正常路径提交后立即写入，检索立即可见；rerank 已接百炼 DashScope，但默认关闭（`dolphin.knowledge.retrieval.rerank-enabled`），且 Coding Plan Key 可能不覆盖 rerank，可用 `DOLPHIN_RERANK_API_KEY` 单独配置；真实效果需有 Key 的环境做 live 验证；向量库默认 `SimpleVectorStore`（内存 + 文件快照）；设 `dolphin.rag.vector-store=qdrant` 可切换为零第三方依赖的 Qdrant REST 适配（自动建 collection、chunkId→UUID 确定性映射、Spring AI filter 下推、scroll 枚举 ID），本机无 Qdrant 实例，协议层已用假服务验证，未做真实集群 live 验证（`DOLPHIN_VECTOR_STORE` / `DOLPHIN_QDRANT_URL` / `DOLPHIN_QDRANT_API_KEY`）。

### 结单后异步质检

结单时在独立线程池异步触发 `QualityAgent` 审查终稿（`VERDICT:PASS/REJECT` 契约行）：REJECT → 工单重开 `ESCALATED` 交人工复核并审计留痕；契约行缺失/多行视为输出不可信，只留痕不重开（质检解析故障不惩罚正常结单）。审计可见 `quality-review` 事件。

人工完结与 AI 结单同口径：`HumanTicketPool.resolve` 同样调度异步质检并沉淀知识草稿（按 `source_ticket_id` 去重，重开/重结不重复建）；质检驳回经领域事件重新放回人工池（`HumanTicketPool.add(ticketId, "质检驳回", opinion)`）。

### 人工工单池

`escalateHuman` 节点（执行验证失败 / 建议不可信 / 高危超范围）不再返回占位文案，而是落队 `HumanTicketPool` 并在回复中给出升级原因：

```bash
# 运营侧接口需 X-Operator-Key;认领人/完结人取自该身份,请求体 owner 已忽略
GET  /api/human-tickets?status=WAITING      # 待办列表(新→旧),需 HUMAN_LIST
POST /api/human-tickets/{ticketId}/claim    # 认领 {} → CLAIMED,需 HUMAN_CLAIM
POST /api/human-tickets/{ticketId}/resolve  # 完结 {"note":"已恢复"} → RESOLVED 且工单转 CLOSED
```

非法状态迁移（未认领直接完结、重复认领）返回 409；任务不存在返回 404；非本人认领的任务由他人完结返回 403（ADMIN 可代完结）。人工任务已落库（表 `human_task`，P0），重启不丢；TODO: 与真实人工系统对接。

## 双入口：REST API 与聊天入口（Chat Intent Router）

同一套多智能体图有两个前置入口，面向不同调用方：

| | 结构化 REST 入口 | 聊天入口 |
|---|---|---|
| 端点 | `/api/tickets/**`（submit/approve/reply/…） | `POST /api/dolphin/chat` |
| 调用方 | 系统集成 / 工单台账 | 终端用户自然语言对话 |
| 鉴权 | `X-API-Key`（`ApiKeyAuthFilter` 只拦 `/api/tickets/**`，租户隔离） | 演示入口暂不鉴权（与告警 webhook/人工池同属过滤器边界外） |
| 会话模型 | 无（工单号即线程） | `sessionId`（缺省 `default`）驱动路由粘性 |
| 受理方式 | 受理即 202，图异步执行 | 受理即回（受理落库+粘性预置，图投递同一线程池异步执行），「进展」查询按状态回复 |

### 聊天链路：消息 → 意图路由 → 能力分发

```bash
curl.exe -s -X POST http://localhost:8080/api/dolphin/chat -H "Content-Type: application/json" -d '{"sessionId":"s1","message":"帮我提个工单,数据库连不上了"}'
# → {"reply":"…","capability":"ticket-flow","matchedBy":"REGEX","confidence":0.9}
```

`ChatController` → `SessionStore.getOrCreate(sessionId)` 取会话上下文 → `IntentRouter.route` 六级降级链（命中即短路，未命中交下一环，便宜→贵）→ `CapabilityRegistry` 分发 Handler。响应携带 `capability/matchedBy/confidence`，可观测"这句话为什么去了那个分支"：

| 级 | 匹配器 | matchedBy | 说明 |
|---|---|---|---|
| 0 | `StickySessionMatcher` | STICKY | 会话粘性短路：流程进行中（如待审批）的消息不再重新分类；含显式换话题词则解除粘性交还后续匹配 |
| 1 | `ExactMatcher` | EXACT | 精确指令 |
| 2 | `RegexMatcher` | REGEX | 描述符内注册正则（find 语义），置信 0.9 |
| 3 | `KeywordMatcher` | KEYWORD | 关键词计数，置信 0.6 起步上限 0.9；多能力平局视为不确定，交下一级裁决 |
| 4 | `LlmIntentClassifier` | LLM | LLM 语义分类，结构化输出 capabilityCode/confidence，低置信或非法 code 一律放弃回落 |
| 兜底 | `ChatFallbackHandler` | FALLBACK | 通用对话（闲聊/翻译/摘要，委托 `DolphinSupervisor`），路由永不落空 |

能力注册表当前三个能力：`ticket-flow`（故障工单，`TicketFlowHandler`）、知识问答（`RagQaHandler`）、`chat`（通用对话，`ChatFallbackHandler`）。

### 会话粘性审批（聊天驱动的 HITL 闭环）

`TicketFlowHandler` 在会话内实现两段式交互，与 REST `POST /api/tickets/{id}/approve` 等价：

1. **提交**：用户说"帮我重启实例 i-abc123" → 受理落库+**粘性乐观预置**（图大概率停在审批前）→ 图投递 `TicketGraphRunner` 异步执行 → 立即回复"已受理工单 T…,正在诊断处理。回复「进展」查询结果;若需审批处置动作,会提示您确认"；图停在 approval 前时粘性已就位，用户回复「同意」直达审批分支；
2. **审批**：用户回复"同意/批准/确认/通过/执行"（拒绝话术：拒绝/不同意/驳回/取消）→ 粘性路由直达审批分支 → **受理闸门**（与 REST 同款 `tryTransition` 条件状态翻转，同步执行——并发正确性关键：工单已被 REST 审批/已结单/已转人工时，聊天侧输家不落决策、清除粘性并按工单实际状态如实告知）→ 决策落 `approval_decision`（approver=`会话:{sessionId}`）+ 审计 `chat-approval` → resume 投递异步 → 立即回复"已批准,正在执行处置动作,完成后可回复「进展」查询结果"；终态由「进展」查询清除粘性，会话回到自由路由；
3. **粘性期内其他消息**：按工单实际状态回复（`TicketStatusService.view` 统一口径）——执行中→"正在处理中,请稍候"；待审批→提示待执行动作与「同意/拒绝」话术；已结单→终稿+清除粘性；已转人工→告知+清除粘性；显式换话题 → 解除粘性交还路由。

与 REST 入口同款语义：受理与执行分离（图执行统一投递 `TicketGraphRunner`，聊天与 REST 共用同一线程池与收尾/补偿链路）、审批先过受理闸门（跨渠道双审只有一个赢家，闸门保持同步）、决策先落 `ApprovalService` 再 resume、结单触发异步质检、投递被拒走补偿三步（系统说明入线程 + 转人工 + 审计留痕，聊天失败不石沉大海）、时间线全量留痕（内部直调可回放，客户视角按租户隔离）。

> 边界说明：①六级中前四级为纯规则、不依赖模型，LLM 分类与通用对话兜底依赖真实模型（offline 桩只脚本化工单图四类 Agent 调用，演示建议用规则级话术）；②聊天入口建单走内部渠道（`TicketService.create(message)`，无租户归属），不出现在任何客户的 `/api/tickets` 列表与查询中（timeline 对客户 Key 同样 404），链路留痕在审计日志与指标中，内部直调视角可回放时间线；③生产化需为 chat 入口接入会话级鉴权并建立会话→客户映射。

### LLM 下游保护（LlmGuard）

全系统 11 处模型调用（Supervisor 工具链、路由 L4 分类、工单图四类 Agent、RAG 问答、质检）统一经 `LlmGuard.call(supplier, action)` 进入（`com/dolphin/llm/LlmGuard.java`）：

- **并发封顶**：`Semaphore(maxConcurrency)`，默认 16（`dolphin.llm-guard.max-concurrency`，按下游配额×0.8 预留）——超出部分在调用方线程上排队等待，不占下游配额也不占 HTTP 线程；
- **失败重试**：默认重试 2 次（共尝试 3 次），线性退避 `retry-backoff-ms × attempt`（默认 500ms 基数）；每次尝试重新竞争许可（退避期间不占配额）；重试耗尽原样抛最后一次异常，由调用方既有降级链路兜底（诊断转人工/质检降级/路由降下一级/问答降级文案），所有 `catch(Exception)` 语义不变；
- **边界（诚实标注）**：不做调用超时——同步 Supplier 无法被安全中断，请求级超时由 HTTP 客户端层（Spring AI 底层 RestClient）负责。

三件事各管一段：工单线程池削峰（有界队列+拒绝补偿）、LlmGuard 封顶下游并发、受理闸门管正确性——削峰≠提速，消化速率由下游 LLM 配额决定，天花板在下游不在自己代码。

### 可观测性（Micrometer 指标）

`spring-boot-starter-actuator` + `micrometer-registry-prometheus` 已引入，`GET /actuator/prometheus` 暴露 Prometheus 文本格式（`management.endpoints.web.exposure.include=health,prometheus`）：

| 指标（Prometheus 名） | 来源 | 含义 |
|---|---|---|
| `dolphin_llm_call_seconds_count/sum/max` | `LlmGuard`（按 action 分桶） | 每次模型尝试的耗时（成败都记录，失败耗时也是容量规划输入） |
| `dolphin_llm_guard_permits` | `LlmGuard` | LLM 并发闸剩余许可；持续为 0=配额打满（"瓶颈在下游"的直接证据） |
| `dolphin_graph_queue_depth` | `TicketAsyncConfig` | 图执行队列排队深度；持续增长=消化速率不足 |
| `dolphin_graph_pool_active` | `TicketAsyncConfig` | 正在跑图的线程数；触顶=并发跑满 |
| `dolphin_notify_queue_depth` | `MqNotifySender` | 通知队列当前深度；持续 >0 = 通知产出快于限速投递 |
| `dolphin_notify_queue_dropped_total` | `MqNotifySender` | 队列满被拒的通知条数（拒绝比静默积压诚实） |
| `dolphin_notify_dead_letter_total` | `MqNotifySender` | 重试耗尽转死信的通知条数 |
| `dolphin_sla_breach_total` | `SlaMonitor`（按 level/priority 分桶） | SLA 超时并成功升级的工单数；与审计 `sla-breach` 同源 |

**采集闭环**：`deploy/` 提供应用 + Prometheus + Alertmanager + Grafana 的 compose 栈，Prometheus 抓取 `/actuator/prometheus`，Grafana 预置 `Dolphin Overview` 面板（HTTP 速率/5xx/p95、SLA 超时、LLM 许可、通知队列、JVM 堆、存活）。告警规则覆盖应用不可达、HTTP 5xx、SLA 超时、LLM 闸门打满、通知丢弃/死信，以及原有的模型 5xx/429 仿真规则。

```bash
cd deploy && docker compose up -d --build
# 应用 http://localhost:8080 | Prometheus :9090 | Grafana :3000 (admin/admin)
```

**容器化**：根目录 `Dockerfile` 多阶段构建（Maven 构建 → JRE 运行，非 root 用户，H2 数据目录挂卷），凭证一律运行时环境变量注入，不写入镜像。只跑监控层（应用在宿主机）时，把 `prometheus.yml` 的 `dolphin:8080` 改为 `host.docker.internal:8080` 即可。

### 限流与合规（租户配额 / PII 脱敏 / 审计保留）

- **API 限流**：`RateLimitFilter` 在认证之后按凭证做固定窗口计数（客户按租户、运营按人员，未认证按 IP），保护 `/api/tickets`、`/api/human-tickets`、`/api/metrics`、`/api/knowledge`、`/api/sla`；超限返回 **429 + `Retry-After`**，指标 `dolphin_rate_limit_rejected_total{scope}`。配置 `dolphin.rate-limit.capacity/window`（默认 120 次/分钟）。
- **租户每日配额**：`dolphin.rate-limit.tenant-daily-quota`（默认 500，0=不限）限制单租户每日提交工单数，防止刷爆受理队列；超限同样 429。
- **PII 脱敏**：审计落库/日志与钉钉通知在出站前统一掩码手机号、邮箱、18 位身份证（`PiiMasker`）；工单原文仍按原样落库供客服处理，脱敏只作用于长期留存/跨系统外发文本。
- **审计保留**：`AuditRetentionJob` 每天按 `dolphin.audit.retention-days`（默认 180，<=0 不清理）删除过期审计行，`V8` 补 `audit_log(at)` 索引；删除量指标 `dolphin_audit_retention_deleted_total`。

- **分布式限流（可选）**：`dolphin.rate-limit.store=local|redis` 切换计数后端。`redis` 用零依赖 RESP 客户端（`SocketRedisConnection`，无 Lettuce/Jedis）执行 Lua `INCR + PEXPIRE`，多实例共享同一计数窗口，`Retry-After` 取自 Redis `PTTL`。`dolphin.rate-limit.fallback=local|deny` 决定 Redis 故障时的降级策略：默认 `local` 退化为单机计数（可用优先），`deny` 直接 429「限流服务暂不可用」（安全优先）。

> 诚实边界：`store=local`（默认）计数在进程内，单实例精确；多实例部署需显式切 `redis`。Redis 客户端只覆盖限流所需命令（AUTH/SELECT/EVAL），不是通用 Redis 客户端。工单原文未做数据库加密，属于后续密钥管理/字段级加密范畴。

### 通知链路：直发 / 进程内 MQ / 真实 RocketMQ（`channel=direct|mq|rocketmq`）

钉钉自定义机器人有 **20 条/分钟**的硬限流，而通知产生点分散在两个生产者（告警诊断 `AlertDiagnosisService`、SLA 加急 `SlaMonitor`）。系统把通知收敛到 `com.dolphin.notify.NotifySender` 接口后面，三种实现按配置切换：

| `dolphin.notify.channel` | 实现 | 语义 |
|---|---|---|
| `direct`（默认） | `DirectNotifySender` | 调用方线程同步直发 `DingTalkNotifier.sendMarkdown`；失败/未配置只留日志。与改造前行为完全一致，离线和既有用例不受影响 |
| `mq` | `MqNotifySender` | `send()` 只把消息放入有界队列（`ArrayBlockingQueue`，默认 200）即返回；`notify-consumer` 单线程按 `interval-ms`（默认 3000ms=20 条/分）逐条投递，失败按 `max-retries`（默认 2）线性退避重试，耗尽转死信计数；队列满立即拒绝（返回 `false` + dropped 计数 + WARN） |
| `rocketmq` | `RocketMqNotifySender` + `RocketMqNotifyConsumer` | 生产者把 JSON（`{title,text}`）投递到 topic/tag；消费组消费后直发钉钉，失败返回 `RECONSUME_LATER` 由 broker 重投，超过重试次数进入死信队列。消息持久化、重启不丢、多实例按消费组分摊 |

要点：

- **进程内 `mq` 零依赖**：内存队列 + 单消费线程模拟 MQ 语义（缓冲 / 限速 / 重试 / 死信），不引入 broker。
- **`rocketmq` 是生产通道**：`rocketmq-client:5.3.1`；nameserver/topic/tag/producer-group/consumer-group/send-timeout 全部配置化（`dolphin.notify.rocketmq.*`）。显式配置 `channel=rocketmq` 时启动失败即快速失败，不静默降级为直发，避免「以为走了 MQ、实际直发」的灰区。
- **诚实边界**：进程内队列**重启即清空、不持久化、单实例无跨进程分发**；`rocketmq` 通道已按官方客户端接入，但**未做真实 broker live 验证**（本机无 RocketMQ 实例，协议行为用 mock 生产者/消费者覆盖）。钉钉未配置时下游只做单次尝试不重试（避免离线空转）。
- **两个队列两种判断**：工单处置队列不上 MQ（瓶颈在下游 LLM 配额，排队不缩短耗时，拒绝转人工更诚实）；通知链路上 MQ（钉钉 20 条/分是硬限流，缓冲 + 限速 + 重试兑现真实价值）。

```bash
# 队列模式（默认 direct，不改任何代码，一行参数切换）
mvn spring-boot:run -Dspring-boot.run.profiles=offline \
  -Dspring-boot.run.arguments="--server.port=39999 --dolphin.notify.channel=mq"
# 触发告警后看消费者线程日志与指标：
#   [dolphin] [notify-consumer] ... 未配置钉钉 webhook,降级日志通知。title=Dolphin 告警诊断:...
#   dolphin_notify_queue_depth 0.0 / dolphin_notify_queue_dropped_total 0.0 / dolphin_notify_dead_letter_total 0.0
```

参数（`application.yml` 的 `dolphin.notify` 块，均可环境覆盖）：`channel`(direct) / `queue-capacity`(200) / `interval-ms`(3000) / `max-retries`(2) / `retry-backoff-ms`(1000，线性基数×n)。

> 回归口径：默认 `direct` 通道下 `demo/walkthrough.sh` 七幕全通（含第六幕 webhook → 异步诊断），通知改造对主流程零回归；`mq` 通道只替换通知投递实现，工单状态迁移与 `timeline` 完全一致。

### 云服务 OpenAPI 接入：`provider=sim|http` + 签名 + 熔断

工单执行/验证不直接依赖云厂商 SDK，而是依赖 `CloudApi` 契约：

| `dolphin.cloud.provider` | 实现 | 说明 |
|---|---|---|
| `sim`（默认） | `CloudApiService` | 进程内模拟器，忠实模拟「控制面受理 ≠ 数据面生效」，离线演示与单测使用 |
| `http` | `HttpCloudApi` + `RestCloudTransport` | 真实 HTTP；目标可以是本应用 `/__mock` 网关（全链路离线验证），也可以是真实云/平台网关 |

- **路径可配**：`dolphin.cloud.paths.*` 换网关/API 版本不改 Java；`base-url` 由 `DOLPHIN_CLOUD_BASE_URL` 注入。
- **三种鉴权**：`none`（mock）/ `bearer`（固定 token）/ `ak-sk`（华为云 SDK-HMAC-SHA256，`CloudSigner` 逐请求签名，含 canonical query 排序与 body 摘要）。凭证缺失在启动期显式失败，绝不无凭证访问真实云。
- **读重试、写不重试**：GET 对连接失败/5xx 有限重试；POST 单次发出，避免重复重启/退款。
- **熔断**：连续失败（连接失败/超时/5xx，4xx 不计）达 `failure-threshold` 后快速失败，`open-duration` 后半开单探测恢复。
- **指标**：`dolphin_cloud_requests_total{method,outcome}`、`dolphin_cloud_request_duration_seconds{method}`。

> 诚实边界：`http` 链路已用本进程 `/__mock` 网关做真实 HTTP 全链路验证（`HttpCloudApiIntegrationTest`），但**未对接真实云厂商账号**；`ak-sk` 签名以固定时钟向量 + 独立重算校验，真实网关联调仍需网关地址与 AK/SK。

### 多实例就绪：四处接口留口（`com.dolphin.cluster`）

单机跑得很好，但横向扩到多实例时，有四处**进程内状态**会出问题：两个实例各自发号可能撞号、SLA 巡检会重复处置同一张单、会话状态只活在进程内存里、任务队列只在自己进程内。本项目没有引入真实中间件，而是沿用 `NotifySender` 的同一范式——**接口 + 默认进程内实现 + 配置切换**——把这四处抽出来；将来接 Redis / 号段服务 / MQ 时只换实现类，调用方一行不动。之后的「D5 持久化」又给**会话存储**与**任务队列**各补了第二套真实实现（直接落在项目自带的 H2/关系库里，不引任何中间件），两套实现之间用配置切换，默认仍是进程内那套。

| 位置 | 接口 | 默认实现（单机） | 多实例时要换什么 |
|---|---|---|---|
| 发号器 | `TicketIdGenerator.next()` | `LocalTicketIdGenerator`：`T` + 时间戳 36 进制 + 进程内自增（**逐字节等同改造前**） | 换 Redis `INCR` / 号段服务；或切 `WorkerTicketIdGenerator`（`T` + 相对 2020-01-01 的毫秒 36 进制 + workerId + 序号，workerId 0~1023，越界直接抛错） |
| SLA 防重 | `SlaBreachGuard.claim(ticketId, at)` | `DbSlaBreachGuard`：条件更新 `set slaBreachAt where id=? and slaBreachAt is null`，返回是否抢到处置权 | **本身已多实例安全**（DB 条件更新即互斥）；留接口是为了能换 Redis `SETNX` 或别的存储 |
| 会话存储 | `SessionStore`（`getOrCreate` / `save` / `evictExpired` / `size`） | `LocalSessionStore`：`ConcurrentHashMap` + TTL 惰性清理；**D5 起另有 `JdbcSessionStore`（共享表 `session_context`），`--dolphin.cluster.session-store.kind=local\|jdbc` 切换** | 换 Redis Hash；契约是「`getOrCreate` 取对象 → 调用方就地改 → `save(ctx)` 写回」，进程内实现的 `save` 是空操作，外置实现必须真持久化 |
| 任务队列 | `TicketTaskQueue.submit(Runnable)` | `LocalTicketTaskQueue`：委托既有 `ticketGraphExecutor`；队列满或执行器已关闭返回 `false`；**D5 起另有 `JdbcTicketTaskQueue`（共享表 `ticket_task`：投递留痕 + 条件更新抢占 + 终态收口 + 超时巡检标 `STUCK`），`--dolphin.cluster.task-queue.kind=local\|jdbc` 切换** | 换 MQ 生产者（提交即返回）；`false` 时调用方就地补偿转人工——这条补偿路径改造前就存在，**拒绝文案改为稳定串**「任务队列背压拒绝(队列已满或执行器已关闭)」，细节留 WARN 日志 |

配置（`application.yml` 的 `dolphin.cluster` 块，均可环境覆盖）：

```yaml
dolphin:
  cluster:
    ticket-id:
      strategy: ${DOLPHIN_CLUSTER_TICKET_ID_STRATEGY:local}   # local（默认）| worker
      worker-id: ${DOLPHIN_CLUSTER_WORKER_ID:0}               # 仅 worker 策略使用，0~1023
    session-store:                                            # D5 持久化
      kind: ${DOLPHIN_CLUSTER_SESSION_STORE:local}            # local（默认，进程内 Map）| jdbc（共享表 session_context）
      idle-ttl: ${DOLPHIN_CLUSTER_SESSION_STORE_TTL:30m}      # 会话空闲回收阈值（jdbc 实现由定时巡检清理）
    task-queue:                                               # D5 持久化
      kind: ${DOLPHIN_CLUSTER_TASK_QUEUE:local}               # local（默认，委托既有线程池）| jdbc（共享表 ticket_task）
      stale-after: ${DOLPHIN_CLUSTER_TASK_QUEUE_STALE_AFTER:5m}  # 超这么久仍未收口即判为滞留（巡检标 STUCK）
```

要点：

- **默认配置下行为与改造前完全一致**：`strategy=local` 时发号仍是「时间戳 36 进制 + 进程内自增」，SLA 防重仍是「同一张单只处置一次」，会话仍是进程内 Map，任务队列仍委托同一个线程池——**单机语义零变化**。
- **两套真实实现之间用 `@ConditionalOnProperty` 切换，只有一个实现的地方才用 `@Primary` 留口**：发号器（`local|worker`）、会话存储（`local|jdbc`）、任务队列（`local|jdbc`）三处都是「默认实现常驻 + 另一套按 `havingValue` 装配」，默认分支全部带 `matchIfMissing = true`——不配任何参数时行为与改造前逐字节一致；SLA 防重守卫目前只有 DB 条件更新一个实现，继续用 `@Primary` 覆盖留口（不用 `@ConditionalOnMissingBean`，不依赖 bean 注册顺序）。
- **诚实边界**：这里**没有引入真实 Redis / MQ**，四处默认实现都是进程内的；`WorkerTicketIdGenerator` **不是标准 64 位 Snowflake**——工单号是给人看的字符串，只需跨进程不重复，不需要时钟回拨那套复杂度。
- **闸门不受影响**：受理闸门是 DB 条件更新（`TicketRepository.transitionStatusIf`），本身就天然多实例安全；本次改造动的是那些真正依赖进程内状态的角落。

```bash
# 发号策略切换（默认 local，不改代码只改参数）
mvn spring-boot:run -Dspring-boot.run.profiles=offline \
  -Dspring-boot.run.arguments="--server.port=39999 --dolphin.cluster.ticket-id.strategy=worker --dolphin.cluster.ticket-id.worker-id=1"

# 等价的 env 写法（容器里推荐：实例号一般来自 K8s StatefulSet 序号，用 env 注入更自然）
DOLPHIN_CLUSTER_TICKET_ID_STRATEGY=worker DOLPHIN_CLUSTER_WORKER_ID=1 mvn spring-boot:run -Dspring-boot.run.profiles=offline
```

实测（`--dolphin.cluster.ticket-id.strategy=worker --dolphin.cluster.ticket-id.worker-id=7`）连发两单：

```text
{"ticketId":"T2S2IVPLK-7-1", ...}   # 实例号位 = 7（base36「7」），进程内序列 1
{"ticketId":"T2S2IVPN9-7-2", ...}   # 同实例序列自增 → 2
```

对照默认 `local` 策略（`demo/walkthrough.sh` 产出）为 `TMWX1LPWM1` 这类「无横杠」格式——两套实现格式不同、互不干扰。注意属性全名是 `dolphin.cluster.ticket-id.worker-id`，写成 `dolphin.cluster.worker-id` 会被 Spring Boot 当作**未知属性静默忽略**（实例号悄悄退回 0），这也是本轮验证时踩到过的坑。

### 会话状态与任务留痕落共享表（D5，`session-store` / `task-queue`）

上表里「将来要换」的两处，D5 先换成本项目**自带关系库**的实现（零新增依赖、零中间件），照旧只改参数不改代码：

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=offline -Dspring-boot.run.arguments="--server.port=39999 --dolphin.cluster.session-store.kind=jdbc --dolphin.cluster.task-queue.kind=jdbc"
# 等价 env 写法
DOLPHIN_CLUSTER_SESSION_STORE=jdbc DOLPHIN_CLUSTER_TASK_QUEUE=jdbc mvn spring-boot:run -Dspring-boot.run.profiles=offline
```

实测（jdbc 双开关起服 + `demo/walkthrough.sh` 八幕全通、`EXIT=0`、0 次等待超时）：

```text
[dolphin] [main] c.d.cluster.JdbcTicketTaskQueue : [task-queue] 使用共享任务表实现(表 ticket_task):投递留痕+抢占标记+孤儿巡检,workerId=31800@DESKTOP-…
[dolphin] [main] c.d.router.JdbcSessionStore      : [session-store] 使用共享表实现(表 session_context):多实例共享会话粘性,空闲 TTL=PT30M
# 第七幕「同意」在 jdbc 模式下仍命中粘性（此时进程内已无 LocalSessionStore Bean，状态只能来自共享表回读）：
[dolphin] [http-nio-39999-exec-…] c.d.router.IntentRouter : … StickySessionMatcher 命中 … [AUDIT] ticketId=demo-chat action=intent-route params=ticket-flow by STICKY
```

停服后用 H2 Shell 直连同一个文件库（默认用户 `sa`，空密码）：

```bash
java -cp $HOME/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar org.h2.tools.Shell \
  -url jdbc:h2:file:./data/dolphin -user sa \
  -sql 'select session_id from session_context; select status, count(*) as n from ticket_task group by status;'
```

```text
SESSION_ID
demo-chat        # 演示会话的粘性状态确实写在共享表里（流程终态清理粘性后 active_capability/pending_ticket_id 为 null）
demo-gate
STATUS | N
DONE   | 10
RUNNING| 1        # 强杀进程时正在跑的图任务，没等到 finish
```

再把「进程没了」这个场景单独验证一次（`--dolphin.cluster.task-queue.stale-after=1s` 起服，等巡检跑过）：

```text
[dolphin] [scheduling-1] c.d.cluster.JdbcTicketTaskQueue : [task-queue] 巡检发现 1 个滞留任务,已标记 STUCK 留痕(不重建执行)
# 库里对应行：STATUS 由 RUNNING → STUCK，detail 记「滞留超过 PT1S 仍未收口(实例崩溃/任务体随进程丢失),需人工核对」
```

**诚实边界**：`ticket_task` 只做「投递留痕 + 条件更新抢占（PENDING→RUNNING）+ 终态收口（DONE/FAILED/REJECTED）+ 定时巡检把超时未收口的标 `STUCK`」，**不做跨进程重建执行**——`TicketTaskQueue.submit(Runnable)` 里只有执行体、没有工单号与可恢复意图，图执行随进程消失，这和「真 MQ 消息契约」不是一回事（也正因如此没有引入任何 MQ 客户端，见上文通知链路的 MQ 语义说明）。另：本地 H2 文件库在**硬杀进程**（演示脚本收尾用的 `Stop-Process -Force`）下不保证保留最近若干条提交（本轮实测出现过硬杀前后同一文件库行数不一致），这是 H2 MVStore 的检查点语义；代码里对 `ticket_task` 没有任何 DELETE，生产换 MySQL 时不受此限。

> 回归口径：默认配置下 `demo/walkthrough.sh` 八幕全通（`EXIT=0`，0 次等待超时），全量 `mvn test` **49 个测试类 310 用例全绿**（多实例改造新增 3 类 12 例；D1 IM 卡片审批新增 4 类 39 例；D5 持久化新增 2 类 10 例）。

## 全链路导览（P1 全链路可见化）

任意一单都可用 `GET /api/tickets/{id}/timeline` 回放完整链路：节点轨迹、执行器基线/验证、审批决策、质检留痕统一按 `audit_log.id` 升序还原（`at` 仅展示——同毫秒事件会并列）。

### 节点表

| 节点 | 实现 | 职责 | 时间线 action |
|---|---|---|---|
| triage | `TriageAgent` + `SlaPriorityRules` | 分类 + SLA 优先级落库 | `graph:triage:enter/exit` |
| diagnosis | `DiagnosisAgent` + `TicketRetriever` | 诊断报告 + PROPOSAL 动作建议 | `graph:diagnosis:*` |
| kbAnswer | `KbAnswerAgent` | 知识问答（RAG 片段注入） | `graph:kbAnswer:*` |
| reply | `ReplyAgent` | 客户可见终稿 | `graph:reply:*` |
| approval | `ApprovalService`（interruptBefore） | 审批决策读取 + 一次性令牌签发 | `graph:approval:*` |
| execute | `ActionExecutor` | 白名单→令牌门禁→幂等→提交→基线/验证 | `graph:execute:*`、`<action>:BASELINE`、`<action>:VERIFY` |
| followup | 结单 + 向量回流 + 异步质检 | 终稿落库、经验回流、`quality-review` | `graph:followup:*` |
| escalateHuman | `HumanTicketPool` | 转人工落队（验证失败/被拒/建议不可信/高危） | `graph:escalateHuman:*`、`human-pool` |

节点轨迹由 `TicketGraphConfig#traced` 统一包装：enter 记输入摘要、exit 记输出摘要 + `cost=<ms>`、异常记 error 后原样重抛；detail 超 200 字符截断，不打印令牌/密钥。

### 时间线 API

```bash
TID=T...   # submit 返回的工单号
curl -s -H "X-API-Key: ak-demo-cust-001" http://localhost:8080/api/tickets/$TID/timeline
```

```json
{
  "ticketId": "T...",
  "ticket": {"status": "CLOSED", "rawMessage": "...", "createdAt": "...", "updatedAt": "..."},
  "decisions": [{"approved": true, "approver": "demo-ops", "reason": "...", "decidedAt": "..."}],
  "events": [
    {"id": 1, "at": "...", "phase": "node", "action": "graph:triage:enter", "summary": "raw=..."},
    {"id": 2, "at": "...", "phase": "node", "action": "graph:triage:exit", "summary": "type=故障 priority=P1 cost=45ms"},
    {"id": 3, "at": "...", "phase": "verify", "action": "restartInstance:BASELINE", "summary": "..."},
    {"id": 4, "at": "...", "phase": "quality", "action": "quality-review", "summary": "PASS opinion=..."}
  ],
  "nodePath": ["triage", "diagnosis", "reply", "approval", "execute", "followup"]
}
```

- `phase` 推导：`graph:` → `node`；含 `:BASELINE`/`:VERIFY` → `verify`；`intent-route` → `router`；`quality-review` → `quality`；其余 → `action`。
- `nodePath` 由 `graph:*:enter` 去重推导；审计为空也返回 200 + 空 events；工单不存在或非本客户单（租户隔离，不泄露存在性）返回 404。
- 零 schema 变更：全部复用 `audit_log` / `approval_decision` / `ticket` 既有表，不分页（单工单量级几十行）。

### 演示剧本

`demo/walkthrough.sh` 八幕：咨询单、故障单审批闭环、拒绝单、免审批直执、人工池认领完结、告警链路、聊天异步受理与粘性审批、IM 卡片审批回调（第七幕走 `POST /api/dolphin/chat`：一句话建单受理即回 → 同会话「同意」闸门+决策落库后续跑投递异步 → 「进展」查询按状态回复 → 并发双发「同意」演示受理闸门，仅一个赢家；第八幕走 `POST /api/im/callback/dingtalk`：合法签名回调 → 幂等 → 闸门 → 决策落库 → resume 图执行，含重投回放与篡改签名拒绝）。每幕头注释标注「链路环节 → 代码入口(file:line) → 预期响应」。offline profile 下零外部依赖：

```bash
# 第八幕需要一个"配了凭证"的回调入口：IM 回调默认留空 = 入口关闭（第八幕会自动跳过并说明原因）。
# 凭证经启动参数注入，且要与脚本侧 IM_TOKEN / IM_AES_KEY / IM_RECEIVE_ID 一致。
mvn spring-boot:run -Dspring-boot.run.profiles=offline \
  -Dspring-boot.run.arguments="--dolphin.im.callback.dingtalk.token=demo-im-token --dolphin.im.callback.dingtalk.aes-key=abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG --dolphin.im.callback.dingtalk.receive-id=demo-receive-id"

bash demo/walkthrough.sh        # 可选 BASE_URL / API_KEY / IM_TOKEN / IM_AES_KEY / IM_RECEIVE_ID 环境变量
```

> 端口与编码提示：脚本默认 `BASE_URL=http://localhost:8080`。若 8080 已被其他程序占用（同端口也会回 200，但响应不是工单 JSON），脚本的启动检查会直接失败并打印实际响应体，此时用 `BASE_URL=http://localhost:39999 bash demo/walkthrough.sh` 覆盖。脚本所有请求体经 stdin（`--data-binary @-`）传递——Git Bash 调用原生 curl 时命令行参数中的中文会按系统代码页转换，走 stdin 可避免请求体被破坏。

> offline 桩分诊只产出 故障/咨询，无法复现「高危/超范围」直达转人工；真实模型下该分支同样以 `nodePath` 终点 `escalateHuman` 呈现，剧本第四幕以「免审批直执」覆盖 autoExecute 分支。

### 跟着链路读代码

1. 入口与受理：`TicketController.submit`/`reply`/`approve` → `TicketGraphRunner`
2. 图定义与节点：`TicketGraphConfig#ticketStateGraph`（节点 93-231，边 233-284）
3. 轨迹包装：`TicketGraphConfig#traced`（enter/exit/error + cost，200 字截断）
4. 执行与验证：`ActionExecutor`（基线采样 107 / 验证 134）
5. 审批决策与令牌：`ApprovalService` + `ApprovalTokenService`
6. 时间线 API：`TicketTimelineController#timeline`
7. 转人工：`HumanTicketPool` + `HumanTicketController`
8. 结单质检：`QualityReviewService`
9. 聊天入口：`ChatController` → `IntentRouter`（六级降级）→ `CapabilityRegistry` → `TicketFlowHandler`（异步受理+粘性审批，图执行投递 `TicketGraphRunner`）
10. LLM 下游保护：`LlmGuard`（全系统模型调用统一闸：Semaphore 封顶+线性退避重试+指标，`com/dolphin/llm/`）
11. IM 审批回调：`ApprovalCallbackController` → `ImCallbackAdapter`/`DingTalkCallbackAdapter`（验签+翻译）→ `ImCallbackDedupService`（幂等）→ `ApprovalService` + `TicketGraphRunner#enqueueApprovalResume`（`com/dolphin/im/`）
12. 多实例留口与 D5 持久化：`ClusterConfig`（装配）→ `SessionStore`/`LocalSessionStore`/`JdbcSessionStore`、`TicketTaskQueue`/`LocalTicketTaskQueue`/`JdbcTicketTaskQueue`、`TicketIdGenerator` 双实现（`com/dolphin/cluster/`、`com/dolphin/router/`）

## Agent 轨迹与评测（V20）

Agent 的每次任务落一条 `agent_run`，每个决策步骤落 `agent_step`，用于回放、评测与成本归因。

- **run/step**：`agent_run` 记录 agent、工单/租户、状态、停止原因、步数、工具调用数、token/成本、耗时；`agent_step` 记录 `PLAN/TOOL/OBSERVE/REPLAN/SYNTHESIZE/REVIEW`、工具名、脱敏摘要、SHA-256 摘要、耗时与异常。
- **工具埋点**：诊断 Agent 的 `ResourceTools/DiagnosisTools` 经 `TracedToolCallback` 装饰，Spring AI 每次工具调用自动写入 step；无轨迹上下文时行为不变。
- **成本归因**：`LlmUsageContext` 增加线程级 usage 监听，`AgentRunContext` 注册后把每次模型调用的 token/成本累加到 run 与最近一步。
- **安全**：摘要统一走 `PiiMasker` 并按 `dolphin.agent.trace.max-summary-chars` 截断；完整输入不落库；轨迹落库失败只告警，不影响 Agent 主流程。
- **查询**：`GET /api/tickets/{id}/agent-trace`（租户/team 范围与工单一致）、`GET /api/admin/agent-runs?status=`、`GET /api/admin/agent-runs/{runId}`、`GET /api/admin/agent-runs/{runId}/children`（需 `METRICS_READ`）。
- **指标**：`dolphin.agent.runs{status}`、`steps{phase}`、`tokens{direction}`、`cost`、`trace.persist.failures{phase}`。
- **评测**：`AgentTrajectoryEvalTest` 用 scripted tool calls 断言必调工具、最大步数、禁用工具与异常收敛；`PlanningVsLegacyEvalTest` 在同一批故障剧本上对照 legacy 单轮轨迹与 planning 循环的证据覆盖、工具调用数、根因收敛、重规划可见性与写操作拦截。

```yaml
dolphin:
  agent:
    trace:
      enabled: true
      max-summary-chars: 2048
```

边界：当前工具级埋点覆盖诊断链路与规划式诊断；分诊/回复/质检仅记录 run 级；轨迹保留期清理与多 Agent 轨迹在后续批次。

## 规划式诊断（B，默认关闭）

在原单轮诊断之外新增 `PlanningDiagnosisAgent`：`Plan → Act → Observe → Replan → Synthesize`。模型只提出假设、解释观测、综合结论；循环、工具白名单、预算、终止条件由确定性 Java 控制。

- **计划契约**：模型输出 JSON（`hypotheses/steps/stopCriteria`），步骤工具只能取白名单：`getInstanceStatus/getMetrics/getLogs/getActiveAlerts/searchSimilarTickets/getServiceTopology/getRecentChanges/searchSimilarIncidents`。
- **预算**：`max-steps`（默认 5）、`max-replans`（默认 2）、`max-tokens`（默认 6000）、`max-duration`（默认 20s）；预算耗尽/非法计划/工具异常/无证据一律 fail-closed 转人工，并记录 `stopReason`。
- **轨迹**：每次 run 记录 `PLAN/ACT/TOOL/OBSERVE/REPLAN/SYNTHESIZE`，可直接从 `/api/tickets/{id}/agent-trace` 回放“计划-取证-结论”。
- **工具面**：只读 `getLogs`、`getActiveAlerts`（sim 默认实现）；`getServiceTopology` 返回确定性模拟拓扑；`getRecentChanges` 按 CI 读取真实 `change_request` 台账近 N 小时摘要（默认 24h，上限 30 天，不含审批链/回滚原因）。写操作仍只能由最终报告建议、由审批令牌与执行器落地。
- **回退**：开关关闭时完全走原 `DiagnosisAgent`，现有行为不变。

```yaml
dolphin:
  agent:
    planning:
      enabled: false
      max-steps: 5
      max-replans: 2
      max-tokens: 6000
      max-duration: 20s
```

边界：当前只覆盖诊断链路；legacy vs planning 对照评测用脚本桩模型验证循环与收敛策略，不代表真实模型推理质量，真实模型计划稳定性需 live 验证。

## 多 Agent 协作（C，默认关闭）

在诊断节点前增加一层确定性协作：`COMMANDER 派发 → INVESTIGATOR 调查 → REVIEWER 评审 → REMEDIATOR 生成意图 → VERIFIER 校验 → COMMANDER 裁决`。

- **调查角色复用**：`Investigator` 由既有 legacy 或 planning 诊断实现注入，不重复实现推理。
- **评审是规则而非模型**：契约非法/报告为空/动作建议置信度低于 `review-min-confidence` 一律拒绝并转人工；无写操作建议则通过。
- **处置意图不执行**：`REMEDIATOR` 只把动作建议渲染成意图文本；`VERIFIER` 校验动作已在 `ActionRegistry` 注册且目标非空，失败转人工。真实执行仍走审批令牌 + `ActionExecutor`。
- **AgentBoard**：按顺序记录角色产出与 handoff（`COMMANDER->INVESTIGATOR`、`INVESTIGATOR->REVIEWER`、`REVIEWER->REMEDIATOR`、`REMEDIATOR->VERIFIER`、`VERIFIER->COMMANDER`），并通过 `agent-handoff` 审计事件留痕。
- **父子轨迹**：`AgentRunContext` 自动把协作 run 下的调查 run 关联到 `parent_run_id`（V22）；`GET /api/admin/agent-runs/{runId}/children` 可查看协作树。
- **轨迹步骤**：协作 run 以 `agent_name=diagnosis-multi`、`mode=MULTI` 写入 V20，回放 `DISPATCH/HANDOFF/REVIEW/REMEDIATE/VERIFY/DECISION`。
- **失败收敛**：调查异常、评审拒绝都返回 `proposalInvalid=true`，沿既有路由转人工，不新增写操作面。
- **回退**：开关关闭时完全走原单 Agent 诊断（planning 开关仍可独立控制）。

```yaml
dolphin:
  agent:
    multi-agent:
      enabled: false
      review-min-confidence: 0.6
```

边界：协作只发生在诊断/意图校验阶段，真正的执行与验证仍在审批执行链；无在线实时看板与多模型并发协商。

## 长期情景记忆（D，V21）

工单结单时把「症状 → 处置」沉淀为 `incident_episode`，诊断时作为只读工具召回相似历史事故。

- **沉淀**：`TicketGraphRunner` 在 CLOSED 收尾后调用 `IncidentMemoryService.captureClosedTicket`，记录租户（`customer_id`）、工单号、CI、症状、处置摘要与质量分（CSAT 归一，无 CSAT 用 0.5）；失败只告警，不影响结单。
- **召回**：`searchSimilarIncidents(query)` 按租户作用域召回 `incident_episode`，中文按单字/双字、英文数字按词做词面相似度，按相似度 → 质量分排序。
- **租户隔离**：模型参数不含 `tenantId`，由 `IncidentTenantContext` 在诊断入口绑定当前租户；非空租户只查本租户，内部渠道（null）查全量。
- **工具面**：`searchSimilarIncidents` 同时接入 legacy 诊断与 planning 白名单（第 8 个只读工具）。
- **边界**：词面检索不是语义向量检索；根因字段暂未单独结构化；情景质量分依赖 CSAT，后续可接入质检结果。

## Agent 平台控制面（V23）

把 Agent/工具从“代码里的硬编码”提升为可治理的台账，支持运行期启停而无需重发布。

| 接口 | 权限 | 说明 |
|---|---|---|
| `GET /api/admin/platform/agents` | METRICS_READ | Agent 定义、版本、阶段、负责人、启停 |
| `PUT /api/admin/platform/agents/{name}` | PLATFORM_MANAGE | 更新启停/版本/负责人，留审计 |
| `GET /api/admin/platform/tools` | METRICS_READ | 工具风险等级与启停 |
| `PUT /api/admin/platform/tools/{name}` | PLATFORM_MANAGE | 启停工具，留审计 |

- **运行期生效**：`planning-diagnosis`/`multi-agent` 台账停用时回退 legacy；工具台账停用时规划白名单判定为不可用。
- **只能收紧不能放开**：工具仍受代码静态白名单约束，台账启用不会让未注册工具被执行。
- **双重防御**：台账缺行按启用处理，避免存量部署因数据缺失而瘫痪。

## 事故管理（V24，第二条 SRE 业务线）

告警按 CI/规则聚合为事故，与工单解耦：工单处理单次诉求，事故表达“一段时间内同一对象的告警簇”。

- **聚合**：Alertmanager webhook 受理后按 `instance/service/job` 或告警规则名合并未解决事故；新告警递增计数并按 P1>P2>P3 升级严重度。
- **状态机**：`OPEN → ACKNOWLEDGED → RESOLVED`；确认/解决走 `INCIDENT_MANAGE`，读走 `INCIDENT_READ`。
- **接口**：`GET /api/incidents`、`GET /api/incidents/{id}`、`POST /api/incidents/{id}/acknowledge`、`POST /api/incidents/{id}/resolve`。
- **指标**：`dolphin.incidents{action=opened|updated|resolved}`。
- **与工单关系**：事故保留 `primary_ticket_id` 关联字段；告警诊断/通知链路不变。

## 变更管理（V17）

把工单里的写操作沉淀为独立的变更单：`DRAFT → PENDING_APPROVAL → APPROVED/REJECTED → SUCCEEDED/FAILED → ROLLED_BACK/CANCELLED`。用于重启、放行端口、退款等影响面大的动作，避免只有「工单已审批」一层保护。

| 接口 | 权限 | 说明 |
|---|---|---|
| `POST /api/changes` | CHANGE_MANAGE | 创建变更；`ticketId` 可空=独立计划变更 |
| `GET /api/changes?status=&ticketId=` | CHANGE_READ | 列表；沿用工单租户/team 可见性 |
| `GET /api/changes/{id}` | CHANGE_READ | 详情 + 审批链 |
| `POST /api/changes/{id}/submit` | CHANGE_MANAGE | 提交会签 |
| `POST /api/changes/{id}/approve` | CHANGE_APPROVE | 记录一票；任一驳回即 REJECTED，批准数达 `requiredApprovals` 才 APPROVED |
| `POST /api/changes/{id}/execute` | CHANGE_MANAGE | 仅 APPROVED 可执行；结果落 SUCCEEDED/FAILED |
| `POST /api/changes/{id}/verify` | CHANGE_MANAGE | 仅 SUCCEEDED 可验证，记录验证结论 |
| `POST /api/changes/{id}/rollback` | CHANGE_MANAGE | 仅 SUCCEEDED/FAILED 可回滚，原因必填 |
| `POST /api/changes/{id}/cancel` | CHANGE_MANAGE | DRAFT/PENDING_APPROVAL/APPROVED 可取消 |

规则：
- 会签按**不同审批人**计数，同一审批人重复决策返回 409；发起人不能审批自己的变更（ADMIN 除外）。
- 状态机拒绝跳步：未审批不可执行、未执行不可验证、终态不可重复推进。
- 关联工单的变更受工单租户/team 数据范围约束；独立计划变更仅运营可见。
- 执行/验证结果由调用方传入（编排层/演示），本模块不直接调用真实云 API。

**工单执行链接入（V18）**：需人工审批的写操作在 `changePrepare` 节点自动建变更单（`source_action/source_target` 记录来源，同一工单+动作+目标复用未终结变更），随后才进入 `approval` 中断。工单审批决策经领域事件回写变更 `APPROVED/REJECTED`；执行结果回写 `SUCCEEDED/FAILED`（`ActionExecutor.SUCCESS/SKIPPED` 视为成功）。免审批动作与无动作工单不产生变更单。接口层的独立变更管理流程保持不变。

## 客户结果通知（V19）

结单/转人工时按客户联系方式外发结果，采用**事务性 outbox**：业务事务内只写 `customer_notification_outbox`（PENDING），提交后尽力发送一次；失败按指数退避（5s→300s）重试，达到 `dolphin.customer.notify.max-attempts`（默认 5）转 `DEAD`，由运维入口重放。

- 联系方式：`customer_contact`（`tenant_id + channel + address`，当前 `WEBHOOK`）；无联系方式时跳过并记日志，不阻断工单。
- 触发：自动结单、人工完结（CLOSED）、转人工（ESCALATED）；事件只携带工单号/租户/结论，避免 ticket 与 notify 模块互相依赖。
- 运维接口（需 `NOTIFICATION_MANAGE`）：`GET /api/admin/customer-notifications?status=DEAD`、`GET /api/admin/customer-notifications/tickets/{ticketId}`、`POST /api/admin/customer-notifications/{id}/retry`、`POST /api/admin/customer-notifications/drain`。
- 指标：`dolphin.customer.notify.pending`（Gauge）、`dolphin.customer.notify.sent/failed{event}`（Counter）。多实例下用条件更新抢占 `PROCESSING`，同一行只被一个实例发送。

## 自动派单 / 技能路由

转人工时按工单分类/子分类匹配静态规则，命中即落团队与处理人；未命中保持共享池待认领。规则在 `application.yml` 的 `dolphin.routing.rules` 中声明，按顺序第一条命中即停止，结果写入审计 `routing:assigned`。

```yaml
dolphin:
  routing:
    enabled: true
    rules:
      - category: 故障
        subcategory: ECS
        team-id: team-ops
        assignee: op-demo-agent
      - category: 咨询
        team-id: team-ops
```

边界：规则是显式配置而非模型决策，可审计、可复现；暂不支持按技能标签、负载、在线状态动态选人，也没有规则管理 API/数据库表。

## Prompt 版本化与离线评测

**版本化**
- 提示词按 `prompts/<id>/<version>.st` 存放（如 `prompts/triage/v1.st`）。
- `prompts/manifest.yml` 记录每个 Prompt 的 active 版本、负责人、更新日期与变更说明。
- `dolphin.prompts.active.<id>` 可覆盖 active 版本；配置了不存在的版本**启动即失败**，不会静默加载旧文件。
- 加载器启动时打印活跃版本，便于排障/面试确认当前口径。

**离线评测门禁**
- `src/test/resources/eval/triage-eval.jsonl`：12 条分诊用例，校验 `product/type/urgency`，准确率阈值 0.90。
- `src/test/resources/eval/reply-eval.jsonl`：8 条回复用例，校验必须出现/禁止出现的措辞（重点防“未审批动作写成已执行”），通过率阈值 1.0。
- `PromptContractTest`：manifest 完整性 + 每个 Prompt 的关键契约（高危取值、PROPOSAL/VERDICT 行、不得越权承诺）+ 缺失版本快速失败。

```bash
mvn -o test -Dtest=PromptContractTest,TriageEvalTest,ReplyEvalTest
```

> 边界：offline profile 用脚本化模型桩，评测的是「Prompt + 解析 + 兜底」流水线确定性，不等价于真实模型效果；真实模型 live 评测需单独配置 Key、样本与成本预算。

## Token / 成本采集

在 **ChatModel 层**加装饰器统一读取 `ChatResponse` 的 usage，Agent 代码零改动、新增 Agent 也不会漏采。

- `dolphin_llm_tokens_total{direction=prompt|completion,model,action}`
- `dolphin_llm_calls_total{model,action}`
- `dolphin_llm_cost_total{model,action}`（按价格表估算）

动作 tag 由 `LlmGuard` 的线程上下文注入（`triage-classify` / `diagnosis` / `reply-draft` 等），重试的每次尝试都会计费。价格表：

```yaml
dolphin:
  llm:
    pricing:
      - model: qwen3.7-plus
        input-per-1k: 0.002
        output-per-1k: 0.006
```

offline 桩会返回模拟 usage，离线演示也能看到 token 指标。

> 边界：成本是估算，不含缓存折扣/阶梯价/币种换算；未配置价格的模型成本记 0，token 仍采集；当前指标按 model/action 聚合，**尚未按租户/工单归因**，也没有预算闸。

## Groundedness（回答支撑度）

确定性检查回答中的**高风险事实**是否能在检索证据中找到出处：

- 资源/订单 ID：`i-abc123`、`sg-demo`、`RF-1`；
- 两位以上数字（端口、错误码、配额、价格等），跳过列表序号。

指标：

- `dolphin_knowledge_groundedness_total{outcome=grounded|unsupported|no_evidence}`
- `dolphin_knowledge_groundedness_fact_coverage`（0~1 分布）

接入点：工单 `kbAnswer` 节点命中无出处事实时写审计 `groundedness:unsupported`；聊天 RAG 入口写 WARN 日志。当前**只留痕不改写回答**，避免在未评审口径前擅自降级。

> 边界：词面匹配只是代理指标，不证明语义蕴含；无证据时不判负（`no_evidence`），避免把通用知识回答误报为幻觉；LLM-as-judge 与自动降级/转人工尚未接入。

## 可展示性（本地作品集）

### 一条命令跑完整演示

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File demo/run-demo.ps1
```

脚本依次完成：离线打包 → 以 `offline` profile 在 `39999` 端口启动 jar（日志 `demo/demo-app.log`）→ 等待 `/actuator/health` 为 `UP` → 执行 `demo/walkthrough.sh` 八幕 → 退出时停止进程。不依赖 Docker、外部中间件或真实模型；可用 `-Port` / `-Mvn` / `-JavaHome` 覆盖默认值。

### 在线接口文档

启动后访问：

- Swagger UI：`http://localhost:8080/swagger-ui.html`
- OpenAPI JSON：`http://localhost:8080/v3/api-docs`

接口文档只描述 HTTP 契约，不改变业务鉴权；需要鉴权的端点仍要带 `X-API-Key` / `X-Operator-Key` / Bearer。

### 测试与覆盖率

```bash
mvn -o test
```

JaCoCo 在 `target/site/jacoco/index.html` 生成覆盖率报告；只报告不设阈值，避免历史模块拖垮构建。

### 入口幂等

`POST /api/tickets/submit` 支持可选 `requestId`：同一凭证（租户）下同一 `requestId` 重复提交只建一张单，第二次起返回首次 `ticketId` 且 `duplicated=true`，不重复跑图。幂等键落在 `request_idempotency(scope, idem_key)`，由数据库唯一约束兜底并发。

### 索引 outbox 运维接口（`KNOWLEDGE_MANAGE`）

- `GET /api/admin/knowledge/outbox?status=FAILED`：按状态回查 + 各状态计数
- `POST /api/admin/knowledge/outbox/{id}/retry`：把 FAILED 重置为 PENDING 并立即消费一次
- `POST /api/admin/knowledge/outbox/drain?batch=20`：手工消费一批 PENDING

### 业务指标面板

`dolphin.business.*` 的 8 个 Gauge（工单总量、自动化率、升级率、审批率、质检通过率、MTTR、SLA 合规率、CSAT）由 `BusinessMetricsBinder` 定时快照，已加入 `deploy/grafana/dashboards/dolphin-overview.json` 面板与 `deploy/prometheus/alert-rules.yml`（outbox 积压告警）。

### 架构文档与 ADR

- [docs/architecture.md](docs/architecture.md)：C4 上下文、分层、受理时序、状态图、认证授权、outbox、配置切换
- [docs/limitations.md](docs/limitations.md)：真实上下游、业务域、工程运维、安全、AI 质量的诚实边界
- [docs/adr/](docs/adr/)：零依赖安全、异步 202、索引 outbox、本地优先可切换、数据库唯一幂等、Flyway 基线、指标快照、诚实边界
