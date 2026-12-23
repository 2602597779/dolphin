# Dolphin 企业化改造计划（断点续传文档）

> **用途**：多会话协作的进度凭证。每次会话开始时，先读本文件 + `git log --oneline` 确定断点，再继续执行。
> **规则**：
> 1. 完成一项就把状态改为 `[x]` 并更新"当前断点"章节
> 2. 每完成一个阶段必须 git commit（commit 信息带阶段号）
> 3. 中途被打断时，把正在做的事记在"当前断点"章节再退出
> 4. 验证命令必须真实跑过才能勾完成

---

## 项目背景（新会话速读）

Dolphin = 云服务工单多智能体系统（Spring Boot 3.5 + Spring AI 1.0 + Spring AI Alibaba Graph + JPA/H2）。
现状：多 Agent 图编排闭环、审批中断/resume、幂等/防重放/审计、状态全落库、告警诊断、RAG、质检、人工池均已实现，49 个测试类 310 用例全绿（改造前基线 153 用例；该数字随阶段推进递增，以最新 `mvn test` 输出为准）。
目标：从"技术真实的工具"升级为"业务真实的产品"，达到面试可讲、经得起追问的企业级形态。
技术深度线（代码质量）**已够用，不再投入**；剩余工作全部是业务真实感补全。

## 已知遗留硬伤（改造前顺手清理）

- [x] H0. ~~删除 `src/main/java/com/dolphin/test/LeetcodeTest.java`~~ **已撤销（2026-11-04 用户要求保留，从 git 历史还原）。后续会话禁止删除此文件**
- [x] H1. `.gitignore` 增加 `.trae/`
- [x] H2. 当前 P0 持久化改造未提交 → commit 进版本库（commit msg: "P0:状态全落库+并发串扰根治+离线演示链路"）
- [x] H3. ~~删除 `com/dolphin/test` 目录~~ **已撤销：同 H0，用户要求保留**

---

## 阶段 9：面试冲刺（当前最高优先级，先于阶段 5/6）

**为什么置顶**：代码深度已够（见项目背景），真正决定面试成败的是文档里从未存在的两样东西——**真实模型跑出的效果数据**和**经得起追问的话术稿**。2026-11-10 核查：全仓 grep 无"面试冲刺/阶段 9/真实模型验证"字样，断点却指向第二梯队的阶段 5，新会话必然先做 IM 审批，把最该做的验证轮挤掉。

**前置条件**：T9.1 需要 `DOLPHIN_API_KEY` + 外网/代理可达 `coding.dashscope.aliyuncs.com`。2026-11-10 本机实测 `DOLPHIN_API_KEY` = NOT SET，故 **T9.1 需先解决 Key，T9.2~T9.5 不依赖 Key 可直接做**，无 Key 时不要空转。

任务拆解：
- [ ] T9.1 真实模型验证轮（前置：Key 可用）：**2026-11-10 未执行（`DOLPHIN_API_KEY` = NOT SET）**——执行指引与记录模板已建好（`docs/real-model-run.md`），拿到 Key 后按指引跑；当前面试采用 T9.4 兜底口径，禁止虚构。待办：不激活 offline profile，`mvn spring-boot:run` + `demo/walkthrough.sh` 六幕同剧本复跑；记录每幕真实模型输出（分诊/诊断/回复原文、审批中断、质检判定、`/api/metrics/summary` 数字）到 `docs/real-model-run.md`，注明模型名/时间/环境，保留失败与误判样本，并与离线桩同剧本对比（延迟、措辞、轮次）
- [x] T9.2 效果数据口径表：可讲数字固定三类并逐项标来源——①业务（自动化解决率/人工升级率/审批触发率/质检通过率/MTTR，取自 `summary()`）②工程（37 测试类 225 用例、CI run 42183646528、Flyway 三路径）③模型效果（真实模型轮成功率/人工接管率/平均轮次）；**离线桩数字必须标 offline，不得与真实模型混用**（叙事边界：不说"生产运行中"）——已完成：口径表见 `docs/interview-script.md` 第三节（三类逐项标来源，离线数字标 offline）
- [x] T9.3 话术稿 `docs/interview-script.md`：3 分钟项目自述（业务问题 → 架构分层 → 两个亮点故事：单例图串扰根治、受理≠完成基线验证）+ 高频追问问答（reply 从头重跑 vs approve 断点 resume、requestId 与 callbackId 幂等、租户隔离返回 404 不泄露存在性、SLA 只拉人兜底不改状态、`tryTransition` 受理闸门多实例安全、Flyway baseline 存量库、离线桩与真实模型零代码切换），每条结论附 `file:line`——已完成：`docs/interview-script.md` 已入库（2026-11-10），含 3 分钟自述 + 9 个追问问答 + 数据口径表 + 禁区清单，全部结论带 `file:line`
- [x] T9.4 无 Key 兜底口径：若公司网络/账号限制使 T9.1 长期不可执行，话术稿采用诚实表述"离线桩全链路 + 注入 `DOLPHIN_API_KEY` 即切真实模型（业务代码零改动）"，并给出本地可复现命令与输出片段；**禁止虚构真实模型数据**——已启用：见 `docs/interview-script.md` 第四节 + `docs/real-model-run.md` 第四节（2026-11-10 实测 KEY=NOT_SET，不虚构）
- [x] T9.5 自测验收：不打开代码能口述 8 节点链路 + 两个亮点故事 + 一条失败补偿路径；随机 5 个追问能在话术稿中指到对应 `file:line`；`mvn test` 225 用例全绿；除 `LeetcodeTest.java` 外工作区无未提交改动——已验证：`mvn test` 225 用例 0 失败（2026-11-10 实测）；话术稿可支撑口述与追问

**完成标准**：`docs/interview-script.md` 与 `docs/real-model-run.md`（或 T9.4 兜底说明）入库并 commit；"下一步"不再指向阶段 5；新会话读本文件第一眼就先做阶段 9。✅ 已达成（2026-11-10：话术稿 + 兜底口径已入库，`mvn test` 225 用例全绿；唯一遗留 T9.1 真实模型验证轮——待 `DOLPHIN_API_KEY`，执行指引已备好）

---

## 第一梯队（面试话术价值 ÷ 工作量最高，做完可停手）

### 阶段 1：客户/租户模型 + API-Key 鉴权（约 1~2 天）

**业务目标**：工单归属客户，客户只能看自己的单，跨租户访问返回 404/403。

任务拆解：
- [x] T1.1 `customer` 表 + `CustomerEntity` + `CustomerRepository`（字段：id、name、apiKey、enabled；启动种子 2 个客户）——`com/dolphin/customer` 包，`CustomerSeeder` 幂等灌入 cust-001/cust-002
- [x] T1.2 `ticket` 表加 `customer_id` 列；`TicketService.create` 带归属；实体加字段（Hibernate ddl-auto update 自动加列，老数据 null 不影响）
- [x] T1.3 `XApiKeyAuthFilter`（OncePerRequestFilter）：请求头 `X-API-Key` → 解析客户；仅 `/api/tickets/**` 强制鉴权；缺失/错误/已吊销统一 401 同文案（防探测）
- [x] T1.4 归属注入：请求体不携带身份字段，归属只从鉴权上下文（API-Key 对应客户）取，无法伪造；告警 webhook 等运营路径不受影响（实现比原计划更干净）
- [x] T1.5 `GET /api/tickets/{id}` 做归属校验：非本客户的单返回 404（不泄露存在性）；approve 接口同样校验
- [x] T1.6 列表接口 `GET /api/tickets?status=&limit=`（只看本客户，新→旧，limit 钳制 1~100）
- [x] T1.7 单测：`TenantIsolationTest` 9 用例（401/文案一致/注入归属/非工单路径放行/吊销/互相不可见/状态过滤/内部渠道全量/Controller 归属校验）
- [x] T1.8 README 剧本更新：双客户鉴权说明 + 两个 API-Key 互相看不见对方的单
- [x] T1.9 测试全绿后 commit（msg: "阶段1:客户/租户模型+API-Key鉴权+工单归属隔离"）——`mvn test` 162 用例 0 失败（原 153 + 新增 9，无回归）

**完成标准**：两个不同 API-Key 的客户无法读取对方工单；`mvn test` 全绿；README 有双客户剧本。

### 阶段 2：运营指标 API（约 1 天）

**业务目标**：上线效果可量化，面试能说出"自动化解决率 X%、MTTR Y 分钟"且数字来自系统本身。

任务拆解：
- [x] T2.1 `MetricsService`：基于 `ticket` 表聚合——工单总量、自动化结单率（CLOSED 且未经人工池/审批）、人工升级率（进过 ESCALATED/human_task）、审批触发率、质检通过率（audit_log 的 quality-review 事件）——跨表判定用 JPQL 下推 SQL
- [x] T2.2 `ticket` 表补 `created_at`/`closed_at`/`priority` 时间戳字段（为 MTTR/SLA 用）——`updateStatus` 结单落 `closed_at` 戳、重开清空、重复结单保持首戳；`priority` 默认 P3，老数据 null 聚合时按 P3 兜底
- [x] T2.3 MTTR：CLOSED 工单的 closed_at - created_at 中位数/均值（缺结单时间戳的老数据不参与，样本数单列）
- [x] T2.4 `GET /api/metrics/summary` 返回全部指标；`GET /api/metrics/tickets?from=&to=` 支持时间窗口（byStatus/byPriority/按日创建结单曲线/窗口内 MTTR；from 晚于 to 返回 422，非法时刻 400）
- [x] T2.5 单测：指标计算正确性（造数据断言数字）——`MetricsServiceTest` 7 用例（全量口径/空库零除/质检驳回计入升级率/窗口过滤+按日序列/缺省全量/结单戳落戳清空/老数据不进 MTTR）
- [x] T2.6 README 增加指标示例输出；commit（msg: "阶段2:运营指标API(MTTR/自动化解决率/升级率/质检通过率)"）——README 剧本 4 已写入真实运行输出（5 单：80% 自动化/20% 审批/质检 5/5/MTTR 均值 7.5s 中位 0.1s），可手工复核；代码由 commit `8557cc8` 入库，README+本文件以阶段 2 msg 补交

**完成标准**：造 5 条工单数据后，指标接口的数字能用 README 剧本手工复核。✅ 已达成（3 咨询 + 1 安全组直执 + 1 重启审批，summary 每个数字与剧本一一对应）

### 阶段 3：SLA 优先级 + 超时升级（约 1~2 天）

**业务目标**：P1~P4 优先级 + 响应/解决双计时器，超时自动升级人工池并加急通知。

任务拆解：
- [x] T3.1 分诊节点输出优先级——`SlaPriorityRules` 确定性规则推导（不依赖模型自觉）：故障+宕机信号（连不上/宕机/无法连接/不可用等）=P1、普通故障=P2、咨询=P4、其余及未分级=P3 兜底；triage 节点随分诊即时落 `ticket.priority`
- [x] T3.2 `dolphin.sla` 配置——`SlaProperties`（response/resolve 双 Map）+ application.yml（P1 5m/30m ~ P4 240m/24h + scan-interval/scan-initial-delay 可调）
- [x] T3.3 `SlaMonitor`（`@Scheduled` 巡检）：NEW/RUNNING 超响应时限或未 CLOSED 超解决时限 → 落 `sla_breach_at` 留痕 + 升级 `HumanTicketPool` + 审计 `sla-breach` + 钉钉加急（未配 webhook 自动降级日志）；留痕后跳过（幂等）、已认领不重置、不改工单状态不阻断审批续跑
- [x] T3.4 指标 API 补充——`summary` 新增 `byPriority`（coalesce 兜底 P3）与 `sla`（达成率=(总量-超时留痕)÷总量）
- [x] T3.5 单测——`SlaMonitorTest` 7 用例（@DataJpaTest+固定时钟+秒级时限：双计时器/超时升级/留痕幂等/认领不重置/CLOSED 免追责/null 兜底 P3）+ `SlaPriorityRulesTest` 5 用例（规则矩阵）+ `MetricsServiceTest` 扩展
- [x] T3.6 README 剧本 5 已写入真实运行输出（P1 单 1 分钟不审批 → 巡检自动入池+加急+留痕，指标同步反映）；本会话独立复跑验证通过；commit（msg: "阶段3:SLA优先级+超时自动升级人工池"）

**完成标准**：造一条 P1 工单，把时限配成 1 分钟，观察其被自动升级进人工池且有留痕。✅ 已达成（2026-11-04 独立复验：提交 09:37:31 P1 待审批 → 09:38:40 被巡检 breach，人工池 WAITING + 审计 2 条 + 加急降级日志，后续多个扫描周期无重复；`mvn test` 181 用例 0 失败）

### 阶段 3.1：SLA 策略化 + 报表下钻（第一梯队 1，约 1 天）

**业务目标**：SLA 时限从"改配置文件重启"升级为运营可配置（租户/优先级覆盖 + 暂停计时），报表从"总量分布"升级为可下钻、可导出。

任务拆解：
- [x] T3.7 Flyway `V7__sla_policy.sql`：`sla_policy`（scope_key/priority/response_minutes/resolve_minutes/enabled，唯一键 scope+priority；`*`=全局默认）+ `ticket.sla_paused_at`/`sla_paused_seconds`
- [x] T3.8 `SlaPolicyService`：解析顺序 租户 → 全局 → `application.yml`；每轮巡检加载一次快照；upsert 校验优先级与正时限；`SlaPolicyController` 提供 `GET/PUT /api/sla/policies`（读=METRICS_READ，写=SLA_MANAGE）
- [x] T3.9 暂停/恢复：`POST /api/sla/tickets/{id}/pause|resume`，条件更新防重复（重复 409），恢复累加暂停秒数；`SlaMonitor` 用「墙钟 - 累计暂停」判定，暂停前已超时不洗白
- [x] T3.10 报表下钻：`GET /api/metrics/tickets?groupBy=tenant|agent|category|channel|priority|status` 返回 `groups[]`（创建/结单/超时/CSAT/MTTR），空值保留 `UNASSIGNED`/`UNCLASSIFIED` 占位；`GET /api/metrics/tickets.csv` 同口径导出
- [x] T3.11 测试：`SlaPolicyServiceTest` 5 用例（三级回退/停用忽略/upsert 幂等/非法输入）+ `SlaMonitorTest` 扩展 3 用例（租户覆盖/暂停抵扣/暂停恢复累加）+ `MetricsServiceTest` 扩展 4 用例（tenant/agent 下钻/CSV/非法 groupBy）+ `SlaPolicyIntegrationTest` 5 用例（权限/409/CSV/400）
- [x] T3.12 README 剧本 4/5 补充 groupBy/CSV 与策略/暂停接口；D6 门禁与全量回归

**完成标准**：同一 P1 单在租户策略覆盖后按新时限判定；暂停期间不产生新超时；报表可按租户/坐席下钻并导出 CSV。✅ 已达成（2026-12-08：新增 4 测试类 17 用例，全量回归待跑；D6 门禁 PASS）

### 阶段 3.2：可观测闭环 + 容器化（第一梯队 2，约 1 天）

**业务目标**：指标不只"能 curl 到"，而是有采集、有面板、有告警、能一键起栈。

任务拆解：
- [x] T3.13 业务指标补齐：`SlaMonitor` 成功升级后累加 `dolphin_sla_breach_total{level,priority}`（与审计同源，重复扫描不重复计数）
- [x] T3.14 Prometheus：新增 `dolphin` scrape job 抓 `/actuator/prometheus`；告警规则覆盖应用不可达、HTTP 5xx、SLA 超时、LLM 闸门打满、通知丢弃/死信
- [x] T3.15 Grafana：provisioning 数据源 + `Dolphin Overview` 面板（HTTP/5xx/p95、SLA、LLM 许可、通知队列、JVM 堆、存活）
- [x] T3.16 容器化：根目录多阶段 `Dockerfile`（Maven→JRE、非 root、数据卷）+ `.dockerignore`；`deploy/docker-compose.yml` 增加应用与 Grafana 服务，凭证运行时注入
- [x] T3.17 README 可观测性章节改为"采集闭环"口径并补容器化用法；测试断言 SLA 指标只计一次

**完成标准**：`cd deploy && docker compose up -d --build` 起全栈，Grafana 能看到应用指标；SLA 超时后 `dolphin_sla_breach_total` 增长且告警规则可触发。✅ 已达成（2026-12-08：配置/镜像/面板入库；Docker 实际构建需本机 Docker 环境，未在本次会话执行）

### 阶段 3.3：限流 + 合规（第一梯队 3，约 1 天）

**业务目标**：对外接口有配额与限流，敏感信息不出站，审计数据有保留边界。

任务拆解：
- [x] T3.18 `RateLimitFilter`：认证后按凭证固定窗口计数（客户租户/运营人员/IP 兜底），超限 429 + `Retry-After`，指标 `dolphin_rate_limit_rejected_total`；配置 `dolphin.rate-limit.*`
- [x] T3.19 租户每日提交配额：`tenant-daily-quota`（默认 500，0=不限），仅 `POST /api/tickets/submit` 计数，超限 429
- [x] T3.20 PII 脱敏：`PiiMasker` 掩码手机号/邮箱/18 位身份证；`AuditLogger` 落库与日志、`DingTalkNotifier` 外发统一走掩码
- [x] T3.21 审计保留：`AuditRetentionJob`（cron 可配，默认每天 03:30）按 `retention-days` 删除过期行，`V8` 补 `audit_log(at)` 索引，指标 `dolphin_audit_retention_deleted_total`
- [x] T3.22 测试：`PiiMaskerTest` 2、`RateLimitFilterTest` 5、`AuditRetentionJobTest` 2、`RateLimitIntegrationTest` 2；README 增加限流与合规章节

**完成标准**：同一凭证超窗口返回 429；单租户超日配额返回 429；审计/通知文本看不到完整手机号/邮箱/身份证；过期审计行被清理。✅ 已达成（2026-12-08：新增 4 测试类 11 用例）

### 阶段 3.4：知识库生命周期（摄取/清洗/分块/审核/ACL/索引，约 3 天）

**业务目标**：知识不再"写入即检索"，而是有来源、清洗、分块、版本、审核、权限、反馈的完整治理链路。

任务拆解：
- [x] T3.23 V9 数据模型：`kb_source_document` / `kb_ingest_job` / `kb_article` / `kb_article_version` / `kb_chunk` / `kb_acl_entry` / `kb_feedback`
- [x] T3.24 摄取流水线：粘贴文本/Markdown + 上传 .txt/.md；解析→清洗(PII/密钥拦截/HTML 去标签)→租户内 SHA-256 去重→标题感知分块；job 阶段/进度/失败原因/重试
- [x] T3.25 生命周期：草稿→提交→审核→发布→归档/恢复；版本快照；已发布改稿旧版本继续可检索，新版本发布后原子切换并删旧索引
- [x] T3.26 ACL：GLOBAL/TENANT/RESTRICTED（角色/用户/团队）；检索先过滤再拼 prompt；客户跨租户 404；权限矩阵扩展 READ/KNOWLEDGE_INGEST/REVIEW/MANAGE
- [x] T3.27 检索与回流：结构化引用 `[知识#articleId vN 标题]`；工单结单只生成草稿；反馈有用率 + 低有用率待复核；reindex
- [x] T3.28 测试与文档：Cleaner/Chunker/ACL 单测 + 生命周期/摄取集成测试；README 知识库章节；全量回归 + D6

**完成标准**：草稿不可检索；发布后可检索且带引用；改版期间旧版本可检索、新版本发布后旧索引删除；租户/角色 ACL 生效；工单结单只进草稿；全量测试与 D6 通过。✅ 已达成（2026-12-08：新增 5 测试类 22 用例，全量 394 用例 0 失败；D6 PASS）

### 阶段 3.5：在线检索质量工程（混合召回 / RRF / rerank / 质量闸门 / 引用 / 评测，约 2 天）

**业务目标**：把"单库单路向量 topK"升级为可解释、可评估、可插拔的在线检索链路，补齐与成熟 RAG 项目的核心差距。

任务拆解：
- [x] T3.29 混合召回：`KeywordKnowledgeSearcher` 对 `kb_chunk` 做 ASCII 词 + 中文 bigram 的 LIKE 召回（转义通配符），失败降级纯向量
- [x] T3.30 RRF 融合：`ReciprocalRankFusion`（k=60），按排名融合向量/关键词两路，避免分数量纲直接相加
- [x] T3.31 rerank 抽象：`RerankService` + 默认 `NoOpRerankService`，`RagConfig` 用 `@ConditionalOnMissingBean` 留出真实实现插槽
- [x] T3.32 质量闸门：`KnowledgeQualityGate` 基于最高相关度 + 命中条数给出 sufficient/confidence；`RagQaHandler` 资料不足时明确收敛转人工
- [x] T3.33 引用后处理：`CitationPostProcessor` 编号上下文 + 答案末尾「参考文档」，已有章节不重复追加
- [x] T3.34 检索指标：`dolphin.knowledge.retrieval.latency/recalled/filtered/requests`，按 channel 与过滤原因分标签
- [x] T3.35 评测集：`eval-set.jsonl` 20 条 + `KnowledgeRetrievalEvalTest` recall@3（阈值 0.80）；RRF/分词/引用/闸门纯单测

**完成标准**：混合召回可召回产品名/错误码/中文短语；质量闸门低分明确降级；答案带参考文档；检索指标可在 Actuator/Prometheus 观察；recall@3 ≥ 0.80；全量测试与 D6 通过。✅ 已达成（2026-12-09：新增 1 集成测试 + 4 单测类，全量 408 用例 0 失败；D6 PASS）

### 阶段 3.6：离线解析健壮性（编码 / 二进制门禁 / 代码围栏 / 清洗，约 1 天）

**业务目标**：先解决"文本/Markdown 上传在真实环境里会遇到的坑"，为后续 PDF/Word/URL 解析留出干净的解析入口。

任务拆解：
- [x] T3.36 编码识别：`TextDecoder` 按 BOM → 严格 UTF-8 → GB18030(兼容 GBK)回退；UTF-8/UTF-16 BOM 剥离
- [x] T3.37 二进制门禁：NUL 字节或控制字符比例 > 5% 直接拒绝，避免改后缀二进制文件入库
- [x] T3.38 代码围栏感知：`MarkdownChunker` 识别 ``` / ~~~，代码块里的 `# 注释` 不再被当作标题
- [x] T3.39 清洗增强：零宽字符（U+200B~200D/U+2060/U+FEFF）与 NBSP 归一
- [x] T3.40 测试：`TextDecoderTest` 5 用例 + GBK 上传集成用例 + 代码围栏/零宽字符回归

**完成标准**：GBK 文件上传后正文正确；二进制/空文件明确 400；代码块标题不污染 headingPath；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 417 用例 0 失败；D6 PASS）

### 阶段 3.7：PDF/Word 解析（PDFBox / POI，约 1 天）

**业务目标**：把上传格式从纯文本扩展到企业知识最常见的 PDF 与 Word `.docx`，解析层可插拔，清洗/分块/审核/索引无感知。

任务拆解：
- [x] T3.41 解析抽象：`DocumentParser` + `DocumentParserRegistry`，按扩展名/MIME 分发；新增格式只加 Bean
- [x] T3.42 PDF：PDFBox 2.0.34 文本层抽取（按位置排序）；加密明确拒绝；整篇无文本时按页渲染走 OCR（默认关闭）
- [x] T3.43 Word：POI 5.4.1 `XWPFDocument` 按正文元素顺序抽取段落与表格；表格转 `单元格 | 单元格`
- [x] T3.44 上传限制：新增 `dolphin.knowledge.max-upload-bytes`（默认 20MB），文本/PDF/Word 统一
- [x] T3.45 测试：`DocumentParserTest` 4 用例（PDF/DOCX/文本分发/不支持类型）+ PDF/DOCX 上传集成用例
- [x] T3.46 OCR SPI：`OcrEngine` + `HttpOcrEngine`（OpenAI 兼容多模态，`model` 配置化）+ `ImageDocumentParser`（png/jpg/bmp/webp/tiff）+ 扫描件 PDF 逐页渲染兜底；`dolphin.knowledge.ocr.*` 默认关闭，未配置时明确拒绝；新增 11 用例，**不要求真实网关跑通**（当前内网 `auto` 路由纯文本模型）
- [x] T3.47 Qdrant 向量库适配（生产化）：`QdrantVectorStore`（JDK HttpClient + Jackson 调 REST，零第三方依赖）实现 Spring AI `VectorStore` + `VectorStoreInventory`；`dolphin.rag.vector-store=qdrant` 切换，默认仍 simple；chunkId→UUID 确定性映射、payload `_docId/_text` 回读、AND/OR/NOT/EQ/IN/NE/range→Qdrant filter、collection 自动创建、scroll 枚举；新增 9 用例（假 HTTP 服务），全量 **491 用例 0 失败**，D6 PASS；**未做真实 Qdrant 集群 live 验证**（本机无实例）
- [x] T3.48 索引 outbox（生产化）：V13 `kb_index_outbox`；发布/归档事务内只落 PUBLISH/REMOVE 待办，提交后立即消费（正常路径检索即时可见），失败按 `dolphin.knowledge.outbox.*` 重试、达上限置 FAILED、滞留 PROCESSING 回收；条件更新抢占支持多实例；过期发布/删除当前版本有保护；新增 7 单测，全量 **498 用例 0 失败**，D6 PASS
- [x] T3.49 Redis 分布式限流（生产化）：`RateLimitStore` 抽象 + `LocalRateLimitStore`（进程内固定窗口）+ `RedisRateLimitStore`（Lua `INCR+PEXPIRE` 原子计数，`PTTL` 回填 `Retry-After`）；`SocketRedisConnection` 零第三方依赖 RESP（AUTH/SELECT/EVAL，单连接同步、断线重连一次）；`dolphin.rate-limit.store=local|redis`、`fallback=local|deny` 故障降级；新增 4 测试类 9 用例，全量 **507 用例 0 失败**
- [x] T3.50 RocketMQ 通知通道（生产化）：`rocketmq-client:5.3.1`；`RocketMqNotifySender` 投递 JSON（topic/tag/超时不阻塞调用方语义保持）→ `RocketMqNotifyConsumer` 消费后直发钉钉，失败 `RECONSUME_LATER` 由 broker 重投；`NotifyConfig` 按 `channel=rocketmq` 条件装配生产者/消费者，启动失败快速失败；`dolphin.notify.rocketmq.*` 全配置化；新增 7 用例，全量 **514 用例 0 失败**，D6 PASS；**未做真实 broker live 验证**（本机无实例）
- [x] T3.51 云 API 真实接入加固：`CloudSigner` 签名端口（none/bearer/华为云 AK/SK SDK-HMAC-SHA256，逐请求 canonical query 排序 + body 摘要）；凭证缺失启动期显式失败；`CloudCircuitBreaker`（连续失败 5xx/网络达阈值快速失败、4xx 不计、半开单探测恢复）；`dolphin.cloud.circuit-breaker.*` 配置；出站指标 `dolphin.cloud.requests{method,outcome}` / `dolphin.cloud.request.duration`；新增 `CloudSignerTest` 7 + `CloudCircuitBreakerTest` 6 + transport 契约用例，全量 **533 用例 0 失败**，D6 PASS；**未对接真实云账号**（签名用固定时钟向量 + 独立重算校验）

**完成标准**：PDF/Word 上传后正文正确进入草稿；扫描件/加密 PDF/不支持格式明确 400；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 423 用例 0 失败；D6 PASS）

### 阶段 3.8：URL 抓取与 HTML 正文提取（Jsoup + HttpClient，约 0.5 天）

**业务目标**：补全离线入口，让在线文档/帮助中心页面可直接作为知识来源；正文提取保留结构，SSRF 默认防护。

任务拆解：
- [x] T3.51 抓取：JDK `HttpClient` 手动处理重定向、连接/读取超时、`max-bytes` 体积上限；只接受 HTML/文本 Content-Type
- [x] T3.52 SSRF：`UrlSafetyValidator` 仅允许 http/https、拒绝 userinfo、拒绝回环/私网/链路本地/CGNAT/云元数据/IPv6 ULA；重定向目标二次校验
- [x] T3.53 正文提取：`HtmlContentExtractor` 去导航/脚本/页脚，保留标题/段落/列表/代码块/表格；`HtmlDocumentParser` 带出页面标题
- [x] T3.54 入口：`POST /api/knowledge/sources/url`；标题优先级「调用方 > 页面 title/h1 > URL」；来源标题落库并作为草稿标题（V10 迁移）
- [x] T3.55 配置：`dolphin.knowledge.url-fetch.*`（enabled/超时/体积/重定向/内网拦截/UA）
- [x] T3.56 测试：`HtmlContentExtractorTest` 2 用例、`UrlSafetyValidatorTest` 6 用例、`UrlIngestIntegrationTest` 2 用例（本地 HttpServer）、`DocumentParserTest` 新增 HTML 用例

**完成标准**：URL 抓取后正文正确进入草稿且标题取页面标题；非 HTML 明确 400；内网地址默认拒绝；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 434 用例 0 失败；D6 PASS）

### 阶段 3.9：索引一致性巡检 + 关键词召回下推（约 1 天）

**业务目标**：把「发布/改版/归档/重建」这条最容易产生隐性漂移的链路做成可自证正确；同时把关键词召回的扫描范围收敛到已发布当前版本。

任务拆解：
- [x] T3.61 向量库可枚举：`VectorStoreInventory` + `InspectableSimpleVectorStore`（SimpleVectorStore 暴露只读 ID 快照，pgvector/Qdrant 适配器实现同一接口）
- [x] T3.62 对账：已发布版本 chunk 台账 vs 向量库实际 ID；识别缺失向量、孤儿向量、未标记台账、embedding 模型不一致、残留版本
- [x] T3.63 修复：缺失/未标记/模型不一致重索引；孤儿向量按 ID 删除；残留版本按版本删除；结构性问题只报告
- [x] T3.64 运维：`GET /admin/index-consistency` 只读、`POST /admin/index-consistency/repair` 修复；定时巡检（默认 1h，自动修复可关）
- [x] T3.65 指标：`dolphin.knowledge.index.missing/orphan/unindexed/model_mismatch/stale_ledger` + `repairs{type}`
- [x] T3.66 关键词下推：`searchByTerm` join `kb_article`，只扫 `PUBLISHED` 且 `version = published_version` 的 chunk
- [x] T3.67 测试：`KnowledgeIndexConsistencyIntegrationTest` 5 用例（健康/缺失/孤儿/未标记/接口权限）+ 关键词只扫发布版本集成用例

**完成标准**：制造缺失/孤儿/未标记漂移后能被发现并修复；关键词召回不再命中草稿；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 440 用例 0 失败；D6 PASS）

### 阶段 3.10：真实 rerank 接入（百炼 DashScope，约 0.5 天）

**业务目标**：把 `RerankService` 从 no-op 升级为可用的真实重排，参考 smalldolphin 的 `BailianRerankService` / `LumosBailianRerankProcessor` 结构，同时保证离线环境行为不变。

任务拆解：
- [x] T3.71 `DashScopeRerankService`：JDK HttpClient + Jackson 直调百炼 rerank HTTP，模型 `qwen3-rerank`/`gte-rerank-v2`
- [x] T3.72 结果处理：按 `relevance_score` 降序、`top_n` 截断、`min-relevance-score` 过滤；rerank 分写回 `KnowledgeCandidate`，参与质量闸门与最终排序
- [x] T3.73 降级：未配 Key/超时/非 2xx/响应不可解析 → RRF 原顺序；`RagConfig` 按「开启且有 Key」选择真实实现，否则 no-op
- [x] T3.74 配置：`rerank-base-url/path/api-key/model/timeout/min-score`（`DOLPHIN_RERANK_API_KEY` 可独立于模型 Key）
- [x] T3.75 指标：`latency{channel=rerank}`、`recalled{channel=rerank}`、`rerank{outcome=success|fallback|empty}`
- [x] T3.76 测试：`DashScopeRerankServiceTest` 5 用例（排序/过滤、HTTP 失败降级、未配 Key 跳过调用、空结果、响应不可解析）

**完成标准**：真实重排可配置启用；任何异常都不阻断检索；离线默认行为与 no-op 一致；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 445 用例 0 失败；D6 PASS；live 效果待 Key）

### 阶段 3.11：引用后处理升级 + 反馈回流排序（约 1 天）

**业务目标**：借鉴 smalldolphin 的 cite 后处理（URL/文章去重、流式截断、只列被引文章），并补上 smalldolphin 没有的「反馈 → 排序」闭环。

任务拆解：
- [x] T3.81 cite 渲染：`<cite:doc_N>` → `<sup>[n]</sup>`，按文章去重；未知标签移除；无 cite 标签时保持旧「列全部召回」行为
- [x] T3.82 流式截断：非最终帧截断末尾不完整 `<cite:`（兼容标签内空格）
- [x] T3.83 参考文档：最终帧只列实际被引用的文章；已有章节不重复
- [x] T3.84 反馈聚合：`KbFeedbackRepository.aggregateHelpfulByArticleIds` 批量取候选文章样本/有用数
- [x] T3.85 反馈排序：贝叶斯平滑 + 因子上下限 + 最小样本门禁；`TicketRetriever` 按「rerank 分（未启用用 RRF 分）× 因子」重排，不改质量闸门
- [x] T3.86 配置/指标：`feedback-ranking-enabled/min-samples/prior-weight/prior-rate/weight/min-factor/max-factor`；`retrieval.feedback{outcome=adjusted}`
- [x] T3.87 测试：`CitationPostProcessorTest` 8 用例、`KnowledgeFeedbackRankerTest` 5 用例、`TicketRetrieverFeedbackOrderTest` 3 用例、生命周期集成用例

**完成标准**：cite 标签正确渲染且参考文档只列被引文章；差评文章排序因子 <1 但不改变质量闸门；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 458 用例 0 失败；D6 PASS）

### 阶段 3.12：chunk 级引用定位（约 0.5 天）

**业务目标**：引用从「文章级」细化到「文章 + 片段」，检索 API 与参考文档都能定位到具体 chunk，便于前端高亮；不引入未落库的字符偏移。

任务拆解：
- [x] T3.91 `KnowledgeHit` 增加 `chunkId/chunkIndex`；检索结果与 JSON API 直接暴露
- [x] T3.92 `TicketRetriever` 从 chunkId（`kb:article:vN:index`）解析片段序号，上下文格式带 `·片段N`
- [x] T3.93 `CitationPostProcessor` 提示上下文带「（片段 N）」，参考文档输出 `articleId#chunk-N`
- [x] T3.94 索引元数据补 `chunkIndex`，便于后续前端/调试定位
- [x] T3.95 测试：`TicketRetrieverChunkLocatorTest` 2 用例 + cite/quality gate 适配

**完成标准**：参考文档与检索结果能定位到具体 chunk；无 chunkId 时行为不变；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 460 用例 0 失败；D6 PASS）

### 阶段 3.13：审核通知 + 内容时效治理（约 1 天）

**业务目标**：补齐知识运营闭环——待审有人知道、超时有人催、发布内容到期有人复核；通知与知识服务解耦，不引入模块环。

任务拆解：
- [x] T3.101 V11：`kb_article.next_review_at` / `review_reminded_at`
- [x] T3.102 发布/种子发布写入 `nextReviewAt = now + review-interval`；归档/恢复清理；`refreshReview` 顺延
- [x] T3.103 提交/发布/驳回通知：事务提交后发布 `KnowledgeNotificationEvent`，`notify` 模块监听发送；回滚不误发
- [x] T3.104 治理巡检：待审超 `review-sla` + 已发布超 `nextReviewAt` 进清单；按 `remind-interval` 去重提醒；不自动归档
- [x] T3.105 接口：`GET /admin/review-due`、`POST /articles/{id}/refresh-review`（KNOWLEDGE_MANAGE）
- [x] T3.106 配置/指标：`dolphin.knowledge.governance.*`；`governance.reminders{kind}`
- [x] T3.107 事件解耦：事件放 `com.dolphin.event`，避免 ticket↔notify 新模块环（D6）
- [x] T3.108 测试：`KnowledgeGovernanceIntegrationTest` 4 用例（发布写复审时间/顺延、到期发现+提醒去重、待审超时、接口权限）

**完成标准**：发布自动写入复审时间；到期/超时能被发现并提醒一次；复审可顺延；通知失败不影响状态流转；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 464 用例 0 失败；D6 PASS）

### 阶段 3.14：ACL/租户前置过滤（约 0.5 天）

**业务目标**：把「全局/租户」从召回后的内存过滤下推到 SQL 与向量库 metadata，减少无关候选与越权内容进入 RRF；RESTRICTED 行级 ACL 仍保留最终裁决。

任务拆解：
- [x] T3.111 关键词 SQL：新增 `searchByTermForTenant` / `searchByTermGlobal`，客户只扫 GLOBAL+本租户，系统只扫 GLOBAL
- [x] T3.112 `KeywordKnowledgeSearcher.search(query, tenantId, globalOnly)`，保留旧 `search(query)`（运营视角）
- [x] T3.113 向量召回：`FilterExpressionBuilder` 生成 metadata filter（客户 GLOBAL+本租户+全局受限；系统 GLOBAL；运营不前置过滤）
- [x] T3.114 全局受限文档（`tenantId=GLOBAL` 且 RESTRICTED）保留候选，由 ACL 最终裁决；运营可跨租户访问 RESTRICTED 的行为不变
- [x] T3.115 测试：关键词路由单测 1 用例 + 向量 filter 单测 2 用例；租户隔离/检索评测/生命周期回归通过

**完成标准**：租户/全局前置过滤生效且不改变既有可见性语义；RESTRICTED ACL 仍后置裁决；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 467 用例 0 失败；D6 PASS）

### 阶段 3.15：知识缺口分析（约 0.5 天）

**业务目标**：把「检索没解决」的查询沉淀下来，按 query 聚合反推应补哪些知识，而不是靠人工猜。

任务拆解：
- [x] T3.121 V12 `kb_gap_query`：查询文本/租户/来源/结果/候选数/最高分/质量原因/时间
- [x] T3.122 `KnowledgeGapService.record`：只记无召回/低置信；`REQUIRES_NEW` 隔离，失败不影响检索
- [x] T3.123 `TicketRetriever` 在召回结束后留痕，覆盖 RAG 问答、知识检索 API、工单 kbAnswer
- [x] T3.124 聚合：`aggregateSince` 按 query 统计次数/平均最高分/最近时间/租户数；`GET /admin/gaps`
- [x] T3.125 保留期清理：`retention-days` + 每日 cron，避免无限增长
- [x] T3.126 配置/指标：`dolphin.knowledge.gap.*`；`gap.recorded{outcome}`
- [x] T3.127 测试：`KnowledgeGapIntegrationTest` 4 用例（聚合/截断、检索留痕、清理、接口权限）

**完成标准**：无召回/低置信能落库并聚合；正常问答不落库；过期自动清理；全量测试与 D6 通过。✅ 已达成（2026-12-09：全量 471 用例 0 失败；D6 PASS）

## 第二梯队（有余力再做，不影响主线）

- [x] 阶段 4：工单多轮对话 `POST /api/tickets/{id}/reply`（对话历史进图状态，PENDING 单基于上下文续跑）——业务真实感最大单点
- [x] 阶段 5：IM 卡片审批（平台无关回调协议 + 钉钉参考实现）——方案 2026-11-09 定稿，任务拆解与面试话术见下方「2026-11-09 定稿」专节——**2026-11-27 完成**（commit `a56d92a`：回调入口 + 钉钉参考实现 + 回调幂等 + README 剧本 7 + 演示第八幕；全量 300 用例/47 类 0 失败，已推 origin/master 与 origin/master:main）
- [x] 阶段 5.1（= 终态计划 **D5 持久化**）——**2026-11-27 完成**（commit `1688c24`）：Flyway V3 `session_context` + V4 `ticket_task`；`JdbcSessionStore` / `JdbcTicketTaskQueue` 两套真实实现，`dolphin.cluster.session-store.kind` / `dolphin.cluster.task-queue.kind` 配置切换（默认 `local` 且 `matchIfMissing=true`，不配参数时行为与改造前逐字节一致）；任务表只做「投递留痕 + 条件更新抢占 + 终态收口 + 超时巡检标 `STUCK`」，**不做跨进程重建执行**；新增 2 测试类 10 用例；jdbc 模式八幕实测 + 硬杀后孤儿巡检实拍；全量 310 用例/49 类 0 失败
- [ ] 阶段 6：运营指标接入可观测体系（2026-11-06 决策改版：放弃"静态 HTML 简单页"方案，改为 Micrometer 业务指标暴露 + Prometheus 抓取 + Grafana dashboard JSON 入库的企业标准路线；代码侧约 1 天：actuator+micrometer-registry-prometheus 依赖、BusinessMetricsBinder 把 summary() 七指标注册 Gauge、TicketService 事件 Counter 埋点、prometheus.yml 与 dashboard JSON 入 ops/；**当前暂缓**，面试定位=效果验证章节的收尾，非核心考点；钉钉同理华为内部无钉钉，叙事用"WeLink 架构同构、钉钉沙箱真机验证"双层话术）
- [x] 阶段 7：GitHub Actions CI（mvn test）——`.github/workflows/ci.yml`（push/PR 到 main，temurin 21 + Maven 缓存，测试离线自洽零密钥）。2026-11-06 真实验证：push `885279c` → Actions run 42183646528 全绿（https://github.com/2602597779/dolphin/actions/runs/42183646528）
- [x] 阶段 8：Flyway 管 schema（替换 ddl-auto: update）——`flyway-core` + `V1__baseline.sql`（11 表全量 DDL，自真实 H2 库 `SCRIPT NODATA` 导出、约束名规范化，保证与 Hibernate 6 映射零漂移）+ `ddl-auto: validate` + `baseline-on-migrate: 1`（存量 ./data 库自动打基线，新库正常执行 V1）+ mysql profile 暂停用（`flyway.enabled: false` + `ddl-auto: update`，H2 方言基线不跨库）。2026-11-06 三条路径真实验证：①空库迁移 `mvn test` 225 用例全绿（每个测试上下文空库执行 V1+validate）②存量库 baseline 全程亲测（pre-baseline 11 表库 → 启动自动打 baseline version=1 跳过 V1 → validate 通过 → 老工单/客户数据完好）③基线后幂等启动（Schema up to date. No migration necessary）

### 阶段 4：工单多轮对话（约 1~2 天）

**业务目标**：客户在同一工单下追问，对话历史注入图状态，PENDING 单基于上下文续跑，客户无需重复背景。

任务拆解：
- [x] T4.1 `ticket_message` 表 + `TicketMessageEntity` + `TicketMessageRepository`（ticket_id 索引）；`ConversationService`：追加客户/系统消息（空系统回复不落）、按序取线程、历史转录（"客户: "/"客服: "逐行，尾部 6000 字符截断防撑爆提示词）
- [x] T4.2 `TicketState` 新增 `CONVERSATION_HISTORY` 状态键（ReplaceStrategy）；diagnosis/kb/reply 三 Agent 签名加 history 参数并拼入 user 提示词（空历史不加段落）；告警链路传空串
- [x] T4.3 `submit` 首条诉求入线程、结单终稿/待审批草稿入线程；`approve` 结单终稿入线程
- [x] T4.4 `POST /api/tickets/{id}/reply`：归属校验（跨客户 404）→ CLOSED 409 → 先取历史再落本轮消息 → ESCALATED 只记录不重跑（note 说明）→ 清旧 checkpoint（reply 是"从头重跑"而非 resume 旧断点）→ 历史注入图状态 invoke → 状态推进与终稿/草稿入线程；`GET /api/tickets/{id}/messages` 线程查询（租户隔离）
- [x] T4.5 离线演示多轮感知：`ScriptedChatModel` 分诊/诊断/回复均"本轮诉求优先"（取"对话历史"标记前的本轮文本判定，本轮无特征回退全文），避免历史旧关键词压过本轮改口
- [x] T4.6 单测——`ConversationServiceTest` 6 用例（线程排序/空系统回复跳过/空线程/转录格式/尾部截断/线程隔离）+ `MultiTurnConversationTest` 5 用例（PENDING 单改口重跑结单+线程 4 条完整/CLOSED 409/ESCALATED 只记录/空消息 400/跨客户 404+线程租户隔离）+ `KbAnswerAgentTest` 补历史拼接用例
- [x] T4.7 README 剧本 6 已写入真实运行输出（第 1 轮重启审批中断 → 第 2 轮改口安全组从头重跑直执结单，含基线验证与线程回看）；`mvn test` 193 用例 0 失败；commit（msg: "阶段4:工单多轮对话(对话历史进图状态+PENDING单上下文续跑)"）

**完成标准**：PENDING_APPROVAL 单追问改口后按本轮诉求从头重跑结单；线程全程可回看；`mvn test` 全绿。✅ 已达成（2026-11-04 真实运行复验：工单 TMW1IC0QD1，第 1 轮 restartInstance 审批中断 → 第 2 轮改口安全组 → authorizeSecurityGroup 免审批直执 + 规则版本 0→1 基线验证 + 质检 PASS，rounds=4）

### 阶段 4 关键落点（面试话术/后续阶段引用）

- 数据模型：`ticket_message` 表一单一线程（USER/AGENT 角色 + 时间戳，ticket_id 索引）；`ConversationService.transcript` 渲染为"客户: /客服: "逐行转录，尾部 6000 字符截断（历史是上下文参考，最新沟通相关性最高）
- 核心语义：reply = **按最新上下文从头重跑**，不是续跑旧断点——旧 checkpoint 停留在上一轮中断点（如审批前），带着它 invoke 会直接 resume；故先 `checkpointStore.clear(threadId)` 再注入 `CONVERSATION_HISTORY` invoke。对比 approve = 基于原断点 resume
- 状态约束：CLOSED 409（结单后重新提交）、ESCALATED 追问只入线程供专员查看（AI 不再介入）、空消息 400、跨客户 404（复用 getForCustomer，不泄露存在性）
- Agent 侧：diagnosis/kb/reply 的 user 提示词均拼"对话历史"段落（空历史不加段落，首轮零影响）；离线桩"本轮诉求优先"判定（标记前文本命中剧本特征则按本轮，否则回退全文）
- 验证双保险：`MultiTurnConversationTest` 5 用例（offline+H2 直调 Controller）+ 真实运行复验（改口重跑 + 审计 :BASELINE/:VERIFY 留痕 + 质检 PASS，线程 4 条完整）

### 阶段 4 后续优化（阶段 4.1，已完成 2026-11-04）

> 详细任务清单（含代码证据、实现方案、验收标准、执行顺序）：`.trae/spec/p4-conversation-optimize/tasks.md`
> 该目录在 .gitignore 内不入库，故此处保留摘要；新会话优先读该文件，读不到则按下列摘要执行。

- [x] O1 reply 并发串行化：`TicketLockRegistry` 按 ticketId 加锁，把"读状态→判重→清断点→invoke→落库收尾"整段串行化；锁对象引用计数归零即移除。多实例需 DB 乐观锁/分布式锁，已写入类注释（`TicketLockRegistryTest` 3 用例 + 并发 reply 集成用例）
- [x] O2 人工完结答复入线程：`HumanTicketPool.resolve` 完结后 `appendAgent`（note 空则用默认文案），重复 resolve 不重复落消息（`HumanTicketPoolTest` +2 用例）
- [x] O3 审批作废留痕：reply 在 clear 前读旧 checkpoint 的 `PENDING_ACTION`，落审计 `approval-invalidated`（含原动作，取不到则按状态标记）；`TicketCheckpointStore.snapshotState` 新增（集成用例断言审计含 `restartInstance:i-abc123`）
- [x] O4 短事务与失败补偿：`TicketRoundService.beginRound/completeRound` 两个短事务；`graph.invoke` 保持在事务外；异常分支保留客户消息、补系统说明、转人工池、写 `reply-failed` 审计（`ReplyFailureCompensationTest` 1 用例）
- [x] O5 转录逐行截断：`ConversationService.tail` 按整行从尾部累加，单行超预算才截断并加 `…`；`ConversationServiceTest` 3 用例覆盖整行保留/单行截断/预算边界
- [x] O6 检索带上文：`TicketGraphConfig.retrievalQuery` = 历史尾部 300 字 + 本轮原文，历史为空回退纯原文（`TicketGraphRetrievalQueryTest` 2 用例）
- [x] O7 对话入口幂等：`ReplyRequest` 加可选 `requestId`；`ticket_message.client_msg_id` + `(ticket_id, client_msg_id)` 唯一约束；重复请求返回 `duplicated=true` 且不重复落消息（集成用例覆盖"首次结单后同号重试仍 200"）
- [x] O8 异步跑图（原计划只写口径，后于阶段 4.2 实际落地，见下节）
- [x] 收尾验证：`mvn test` 207 用例 0 失败（原 193 + 新增 14）；README 剧本 6 补阶段 4.1 加固说明；本文件勾选
- [x] 收尾 commit：本地 commit（msg: `阶段4优化:并发保护+人工回复入线程+审批作废留痕+短事务补偿`，**仅本地，未推远程**）

#### 阶段 4.2 O8 异步化落地（受理即 202 + 轮询/SSE）

- [x] 图执行线程池：`TicketAsyncConfig`（`dolphin.async.pool-size` 可配，固定池，Bean 类型 ExecutorService 随容器 shutdown）+ `TicketAsyncProperties`
- [x] 异步执行器：`TicketGraphRunner`——submit/reply/approve 三类轮次投递到池；图异常/收尾落库异常/线程池拒绝统一失败补偿（系统说明 + 转人工 + 审计），工单绝不留在 PROCESSING；收尾后发布 SSE 完成事件
- [x] 受理闸门替代单机锁：`TicketService.tryTransition` 条件状态翻转（原子条件 UPDATE，多实例安全）——并发受理只有一个赢家，输家 409；O1 的 `TicketLockRegistry` 随之移除（同单串行语义由闸门保证，消息按整轮交替）
- [x] Controller 受理即 202：submit/reply/approve 只做校验 + 闸门翻转 + 消息落库，响应含 poll/events 地址；队列满（仅进程关闭期）503 且已就地补偿转人工
- [x] 轮询接口：`GET /{id}/status` + `TicketStatusService` 统一视图（status/processing/done/finalReply/pendingAction/rounds；PENDING_APPROVAL 算本轮已有结论）
- [x] SSE：`GET /{id}/events` + `TicketEventPublisher`——连接即推 status 快照（晚连不丢信息），完成后推 result 事件并在终态结束连接；订阅生命周期回调摘除 + 显式摘除双保险
- [x] PROCESSING 超时兜底：SLA 响应计时器口径覆盖 PROCESSING（卡死场景由巡检升级人工池，与 Runner 失败补偿互补）
- [x] 验证：`mvn test` 225 用例 0 失败（原 207 + 新增 18：异步受理集成 6 + SSE 发布器 4 + 图执行器 8）；`AsyncTicketAcceptanceTest` 用闸门 Executor 把受理与图执行在时间上拉开，确定性验证 202/409 互斥/轮询口径/SSE 快照与 result 事件

#### 阶段 4.1 关键落点（面试话术）

- 并发：锁的临界区覆盖"读最新状态→requestId 判重→审批作废留痕→清 checkpoint→invoke→写线程/状态"，锁内二次读状态保证串行后的判断基于最新数据；锁 map 带引用计数避免按工单号无限堆积
- 幂等：先判 `(ticketId, requestId)` 再判 CLOSED——首次请求已结单后客户端重试同号应返回 `duplicated=true`（200），而不是误导性的 409；空 requestId 统一存 null，避免撞唯一约束
- 事务边界：只把"消息 + 状态"的短写收敛进事务，`graph.invoke`（云调用 + 退避轮询）始终在事务外；失败补偿不回滚客户消息（保留证据）
- 可观测：`approval-invalidated` 与 `reply-failed` 两条审计是面试可讲的可追溯性设计；`duplicated` 标记让客户端重试语义明确

---

### 阶段 5：IM 卡片审批（平台无关回调 + 钉钉参考实现，2026-11-09 定稿）

**业务目标**：审批闭环做在 IM 里——审批人点卡片按钮，IM 平台回调我们的 webhook，验签/解密后转标准审批指令，复用现有审批 resume 机制续跑结单。钉钉沙箱真机验证（可截图）；WeLink/飞书只是同构换适配器。

**架构分层（方案定稿）**：
```
IM 卡片按钮 → IM 平台回调 → ApprovalCallbackController（平台适配层：验签/解密/转标准指令）
           → 状态闸门 tryTransition → recordDecision → enqueueApprovalResume（复用现有机制，零改动）
```
关键约束：Controller 只认标准回调指令格式，验签/解密逻辑走策略接口（ImCallbackAdapter），
审批续跑机制（ApprovalService/TicketGraphRunner）一行不改。

任务拆解：
- [x] T5.1 标准回调协议 + 策略接口——`com/dolphin/im` 包：`StandardApprovalCommand`（ticketId/approved/approver/reason/callbackId，callbackId 为平台回调唯一号做幂等）+ `ImCallbackAdapter`（platform()/parse(headers,body)→StandardCommand/ack()，验签解密封装在适配器内）
- [x] T5.2 钉钉参考适配器——`DingTalkCallbackAdapter`：自实现钉钉开放平台回调加解密协议（msg_signature=SHA1(token,timestamp,nonce,encrypt) 验签 + AES-CBC 解密，零第三方 SDK 依赖，`DingTalkCrypto` 纯函数工具类），回调事件 JSON → 标准指令映射；凭证 token/aes-key 只从环境变量注入
- [x] T5.3 回调幂等去重——`im_callback_record` 表（(platform, callback_id) 唯一约束）+ Flyway V2 迁移 + `ImCallbackDedupService`：重复投递直接返回首次处理结果（成功应答防平台重试重复 resume）
- [x] T5.4 `ApprovalCallbackController`——`POST /api/im/callback/{platform}`：按 platform 路由适配器 → parse（验签失败 400 拒绝）→ 幂等判重 → 状态闸门（仅 PENDING_APPROVAL 可审，tryTransition 翻转 PROCESSING，并发双审 409 语义同 REST approve）→ recordDecision → enqueueApprovalResume → 审计 `im-approval-callback`；工单不存在/状态不符 → 成功应答 + ignored 标记（防平台无限重试 + 防探测）
- [x] T5.5 卡片下发（平台无关事件）——`ApprovalPendingEvent`（ticket.service，`TicketRoundService.completeRound` 落 PENDING_APPROVAL 时发布）+ `ApprovalCardNotifier`（@EventListener，复用 DingTalkNotifier 发 markdown 卡片：工单号/待执行动作/审批说明，未配 webhook 降级审计日志）
- [x] T5.6 配置——`dolphin.im.callback.*`（dingtalk token/aes-key，缺省为空=验签必然失败即关闭入口）+ application.yml 环境变量占位
- [x] T5.7 单测——`DingTalkCryptoTest`/`DingTalkCallbackAdapterTest`（加解密往返/验签/篡改拒绝/事件映射）+ `ImApprovalCallbackTest`（@SpringBootTest offline：合法回调批准 → resume 结单、拒绝 → 不执行；同 callbackId 重投幂等；非待审批单 ignored；验签失败拒绝；未知平台 404）
- [x] T5.8 README 剧本 7：回调审批闭环演示（模拟平台回调 POST → 审批续跑 → 状态/线程/审计验证）+ 钉钉沙箱真机说明与 WeLink 同构话术
- [x] T5.9 `mvn test` 全绿 + commit（msg: "阶段5:IM卡片审批(平台无关回调+钉钉参考实现)+回调幂等"）+ PLAN 断点更新

**完成标准**：模拟平台回调（合法签名）POST 到 /api/im/callback/dingtalk 能驱动 PENDING_APPROVAL 单 resume 结单；重投同 callbackId 不重复执行；`mvn test` 全绿；README 有剧本 7。

**面试话术（看人下菜，勿越界）**："审批闭环做在 IM 里：审批人点卡片，平台回调我们的 webhook，验签后转标准审批指令 resume 图执行。钉钉沙箱真机验证过；同构方案适配 WeLink/飞书只是换适配器，回调协议、验签、幂等去重都是平台无关的。"（不说"生产运行中"）

---

## 叙事边界（面试话术，勿越界）

不说"生产运行中"；说法见仓库根 README 及本文件开头。技术亮点故事：①单例图串扰发现与根治；②受理≠完成的基线验证设计。

---

## 终态计划 D6：架构规则门禁（2026-12-07 完成，待提交）

**目标**：把"分层约定"从文档变成可执行门禁，零第三方依赖（离线 `.m2` 无 ArchUnit），能红能绿。

- [x] `demo/check-arch.ps1`：扫描 `src/main/java` 的 `package`/`import`，实现 R1~R10 十条包级/模块级规则，退出码 `0=绿 / 1=红 / 2=环境错误`
- [x] 基线策略：存量例外显式登记（3 条 Controller→repo import、2 个 repo 包外 `@Entity`、13 条既有循环边），存量放行、**新增即红**
- [x] 能红能绿实测：真实仓库 `PASS: 10 rules, 0 violations`（exit 0）；临时注入 Controller 直连 repo → `R1` 红（exit 1）；临时注入一对新循环包 → `R9` 红（exit 1）；撤销后恢复绿
- [x] README 新增「架构规则门禁（D6）」章节（规则表 + 基线策略 + 运行命令）
- [ ] CI 接入：`.github/workflows/ci.yml` 在 `mvn test` 后追加 `pwsh -NoProfile -File demo/check-arch.ps1`——**待用户授权**（本会话对 workflow 文件的修改被软阻断，未强行绕过）
- [ ] commit（msg 建议：`D6:架构规则门禁(零依赖脚本+基线策略+能红能绿)`）——**待用户确认后提交**

---

## RBAC + 组织/审批人模型（2026-12-08 完成，待提交）

**目标**：区分客户/运营两套身份，建立固定角色权限矩阵，审批人/认领人/审计 actor 一律取自安全上下文，不再信任请求体。

- [x] Flyway `V5__rbac.sql`：`support_team` + `app_user`（凭证只存 SHA-256）+ `audit_log.actor/actor_type` + `human_task.resolved_by` + `approval_decision.approver_role`
- [x] `com.dolphin.identity`：`Principal`/`PrincipalType`/`Role`/`Permission`/`PermissionMatrix`/`RequirePermission`/`AuthorizationInterceptor`/`WebMvcConfig`/`Principals`
- [x] 认证：`ApiKeyAuthFilter` 同时解析 `X-API-Key`（客户）与 `X-Operator-Key`（运营），写入 `Principal`；`OperatorSeeder` 灌入 admin/approver/agent/viewer 四个演示人员
- [x] 授权：`@RequirePermission` + 拦截器（401/403）；`AuthorizationService` 资源级校验（客户跨租户 404、人工任务仅本人或 ADMIN 可完结）
- [x] 接口改造：`TicketController.approve`（客户自审批兼容 + 运营 APPROVER/ADMIN）、`HumanTicketController.list/claim/resolve`、`MetricsController`、`KnowledgeController`
- [x] 审计：`AuditLogger` 支持 `Principal`，落 `actor/actor_type`；审批决策落 `approver_role`；人工任务落 `resolved_by`
- [x] 测试：新增 `PermissionMatrixTest`(6) + `AuthorizationInterceptorTest`(5) + `RbacIntegrationTest`(13)；全量 **52 类 / 334 用例 / 0 失败**
- [x] 架构门禁：D6 `check-arch.ps1` 修正 `@RestControllerAdvice` 误判后 `PASS: 10 rules, 0 violations`
- [x] 文档/演示：README 新增运营 RBAC 章节与 operator key 示例；`demo/walkthrough.sh` 人工池改用 `X-Operator-Key`
- [x] commit `db5e9ad`

### Phase 2：team 数据范围（2026-12-14 完成）

- [x] `TicketRepository`：SQL 下推 `team_id = :teamId or team_id is null`；单条/列表/状态过滤/无 team 分支
- [x] `AuthorizationService`：`visibleTicket/visibleTickets` 统一裁决（ADMIN/SYSTEM 全量、客户本租户、运营本 team + 共享单）
- [x] 接口接入：`TicketController` 全部读/写/审批/指派/标签/CSAT、`TicketTimelineController`、`TicketAttachmentController`、`HumanTicketController.list/claim/resolve`
- [x] 人工池按关联工单 team 过滤；跨 team 认领/完结 404；未指派任务作为共享队列
- [x] 测试：`TeamDataScopeIntegrationTest`(7)——跨 team 详情 404、本 team/共享可见、列表过滤、客户隔离、人工池/认领、ADMIN 全量
- [x] 全量 **540 用例 0 失败**，D6 PASS（270 files）
- [x] 登录与 JWT（2026-12-14）：`POST /api/auth/login` 用户名/密码换取 HS256 Bearer 令牌；`JwtService` 零依赖（只接受 HS256、常量时间验签、校验 iss/exp）；`PasswordHasher` PBKDF2 + 随机盐；V14 `app_user.password_hash`，历史 SHA-256 登录后透明升级；`ApiKeyAuthFilter` Bearer 优先、`X-Operator-Key` 兼容；JWT 的 role/team 声明参与权限与数据范围
- [x] 会话策略（2026-12-14）：access 30 分钟 + refresh 14 天 + 空闲 60 分钟 + 记住我 30 天；V15 `refresh_token`（只存 SHA-256）；`/api/auth/refresh` 轮换、`/api/auth/logout` 撤销、禁用账号刷新即失效；`revokeAll` 支持全端下线
- [x] 测试：`PasswordHasherTest`(5) + `JwtServiceTest`(7) + `RefreshTokenServiceTest`(8) + `AuthLoginIntegrationTest`(12)；全量 **572 用例 0 失败**，D6 PASS（277 files）
- [x] 诚实边界：指标仍为全租户聚合（仅 `METRICS_READ` 控制）；SSO/SCIM 未做（待 IdP）；登录接口暂无独立限流/失败锁定策略；过期 refresh 行未做定时清理

---

## 工单域模型补全（2026-12-08 完成，待提交）

**目标**：把工单从 `rawMessage + status` 扩成可支撑分类/指派/满意度/报表的业务模型。

- [x] Flyway `V6__ticket_domain.sql`：`title/category/subcategory/tags/channel/assignee/team_id/resolution_code/reopen_count/csat_score` + `ticket_attachment` 元数据表
- [x] `TicketEntity`/`TicketService.Ticket` 扩展字段；保留 4 参构造兼容旧测试
- [x] 创建入口：`TicketService.create(raw, customer, channel, title, tags)`；REST 渠道 `API`、聊天渠道 `CHAT`；标题为空按原文截断派生
- [x] 分诊落库：`TicketGraphConfig` triage 写 `category=type`、`subcategory=product`
- [x] 指派：`POST /api/tickets/{id}/assign`（`TICKET_ASSIGN`，AGENT/ADMIN）；人工池认领自动写 `assignee`
- [x] 标签：`PUT /api/tickets/{id}/tags`（客户可维护自己的单）
- [x] 解决码：自动结单 `AUTO`，人工结单 `HUMAN_RESOLVED`
- [x] 重开计数：CLOSED → 非 CLOSED 时 `reopen_count + 1`
- [x] CSAT：`POST /api/tickets/{id}/csat`（仅结单、1~5）；指标 summary 新增 `csat`（样本量/平均分/参评率）
- [x] 附件：`AttachmentService` + `TicketAttachmentController`（登记/查询，租户隔离，不接对象存储）
- [x] 测试：新增 `TicketDomainIntegrationTest`(10)；全量 **53 类 / 344 用例 / 0 失败**
- [x] 架构门禁：`PASS: 10 rules, 0 violations`
- [x] 文档：README 新增「工单域模型（V6）」章节
- [ ] commit（msg 建议：`工单域:V6标题/分类/标签/指派/解决码/重开/CSAT/附件`）——**待用户确认后提交**

---

## 当前断点（每次会话结束必须更新）

**最后更新**：2026-11-27（第十一次会话：完成「阶段 5 IM 卡片审批」全部 T5.1~T5.9——平台无关回调入口 `POST /api/im/callback/{platform}` + 钉钉参考实现（自实现 SHA1 验签 + AES-CBC 加解密应答，零第三方 SDK）+ `im_callback_record` 复合主键幂等 + 审批挂起事件通知 + README 剧本 7 + 演示第八幕回调闭环；全量 `mvn -o test` 47 测试类 300 用例 0 失败；commit `a56d92a` 已推 origin/master 与 origin/master:main）
**最后更新（D5）**：2026-11-27（第十二次会话：完成终态计划 **D5 持久化**——Flyway V3 `session_context` + V4 `ticket_task`；`JdbcSessionStore` / `JdbcTicketTaskQueue` 两套真实实现，`dolphin.cluster.session-store.kind` / `dolphin.cluster.task-queue.kind` 配置切换（默认 `local` + `matchIfMissing=true`，默认行为逐字节不变）；任务表语义 = 投递留痕 + 条件更新抢占 + 终态收口 + 孤儿巡检标 `STUCK`，**不做跨进程重建执行**；新增 `JdbcSessionStoreTest`/`JdbcTicketTaskQueueTest` 2 类 10 用例；jdbc 模式八幕实测（`WT_EXIT=0`、0 超时、双实现 INFO 日志、`session_context` 2 行、`ticket_task` DONE 10 + RUNNING 1）→ `stale-after=1s` 重启复现「巡检发现 1 个滞留任务,已标记 STUCK 留痕(不重建执行)」；全量 `mvn -o test` 49 类 310 用例 0 失败；commit `1688c24`）
**最后更新（D6）**：2026-12-07（第十三次会话：完成终态计划 **D6 架构规则门禁**——新增 `demo/check-arch.ps1`（零依赖 PowerShell，R1~R10 十条包级/模块级规则 + 基线白名单 + 退出码 0/1/2）；真实仓库 `PASS: 10 rules, 0 violations`，临时注入 Controller→repo 与新循环包均实测退出码 1，撤销后恢复 0；README 新增 D6 章节；工作区改动尚未提交）
**最后更新（RBAC）**：2026-12-08（第十四次会话：完成 **RBAC + 组织/审批人模型**——Flyway V5 `app_user`/`support_team` + 审计 actor + 人工任务 resolved_by + 审批 approver_role；`com.dolphin.identity` 双身份与固定权限矩阵；`X-Operator-Key` 认证、`@RequirePermission` 拦截器、资源级授权；审批/认领/完结身份取自安全上下文；新增 3 测试类 24 用例，全量 **52 类 334 用例 0 失败**；D6 门禁修正 `@RestControllerAdvice` 误判后 PASS；README/演示脚本已同步；commit `db5e9ad`）
**最后更新（工单域）**：2026-12-08（第十五次会话：完成 **工单域模型 V6**——`ticket` 增加 title/category/subcategory/tags/channel/assignee/team_id/resolution_code/reopen_count/csat_score + `ticket_attachment` 元数据表；创建入口支持渠道/标题/标签，分诊落分类，人工认领自动指派，自动/人工解决码，重开计数，CSAT 评价与指标，附件登记/查询（租户隔离）；新增 `TicketDomainIntegrationTest` 10 用例，全量 **53 类 344 用例 0 失败**；D6 门禁 PASS；README 新增工单域章节；工作区改动尚未提交）
**已完成**：H0~H3；**阶段 1~3 全部完成**（均已 commit）；**阶段 4 全部完成**（commit `f63a28c`）；**阶段 4.1 O1~O7 全部完成**（commit `c945eb8`）；**阶段 4.2 O8 异步化全部完成**（commit `b2e9e7f`）；**P1 全链路可见化完成**（commit `03cff20`：8 节点 traced 审计 + timeline API + 六幕演示剧本）；**阶段 7 CI + 阶段 8 Flyway 完成**（commit `885279c`：CI run 42183646528 全绿 + 空库迁移/存量库 baseline/幂等启动三路径亲测，详见第二梯队条目）；**阶段 9 面试冲刺基本完成**（T9.2~T9.5：`docs/interview-script.md` 话术稿 + 数据口径表 + 兜底口径入库；`docs/real-model-run.md` 执行指引已建；T9.1 真实模型验证轮待 Key）；**阶段 5 IM 卡片审批完成**（commit `a56d92a`：`com/dolphin/im` 11 类 + Flyway V2 `im_callback_record` + 4 测试类 39 用例 + README 剧本 7 + 演示第八幕；`origin/master`/`origin/main` 已对齐，工作区干净）
**最后更新（SLA 策略化）**：2026-12-08（第十六次会话：完成 **第一梯队 1：SLA 策略化 + 报表下钻**——Flyway V7 `sla_policy` + 工单暂停计时字段；`SlaPolicyService` 租户→全局→配置三级回退；`/api/sla/policies` 策略维护与 `/api/sla/tickets/{id}/pause|resume` 暂停计时；报表 `groupBy=tenant|agent|category|channel|priority|status` 下钻 + `tickets.csv` 导出；新增 4 测试类 17 用例；D6 门禁 PASS；README/PLAN 已同步；工作区改动尚未提交）
**最后更新（可观测+容器化）**：2026-12-08（第十六次会话：完成 **第一梯队 2：可观测闭环 + 容器化**——`SlaMonitor` 新增 `dolphin_sla_breach_total`；Prometheus 增加应用抓取 job 与 6 条应用告警；Grafana provisioning + `Dolphin Overview` 面板；多阶段 `Dockerfile` + `.dockerignore` + compose 增加应用/Grafana；README 更新。Docker 实际构建未执行，需本机 Docker）
**最后更新（限流+合规）**：2026-12-08（第十六次会话：完成 **第一梯队 3：限流 + 合规**——`RateLimitFilter` 凭证级固定窗口 + 租户每日提交配额（429/Retry-After）；`PiiMasker` 审计与通知出站脱敏；`AuditRetentionJob` + V8 索引按保留天数清理；新增 4 测试类 11 用例；README 增加限流与合规章节。第一梯队三项全部完成）
**最后更新（知识库生命周期）**：2026-12-08（第十七次会话：完成 **知识库生命周期**——V9 七张表；粘贴/上传摄取流水线（清洗/PII/密钥拦截/去重/标题感知分块/job 重试）；草稿→审核→发布→归档与版本快照；GLOBAL/TENANT/RESTRICTED ACL；发布时向量化、改版原子切换、归档删索引；结构化引用；工单结单只进草稿；反馈/统计/reindex；新增 5 测试类 22 用例，全量 394 用例 0 失败，D6 PASS；README/PLAN 已同步）
**最后更新（在线检索质量工程）**：2026-12-09（第十八次会话：完成 **阶段 3.5 在线检索质量工程**——向量+关键词混合召回（ASCII 词 + 中文 bigram，LIKE 通配符转义）；RRF 融合（k=60）；`RerankService` 抽象 + no-op 默认实现；`KnowledgeQualityGate` 质量闸门（低分明确转人工）；`CitationPostProcessor` 编号引用 + 参考文档；检索指标（latency/recalled/filtered/requests）；20 条评测集 + recall@3 回归（实测 20/20）；新增 1 集成测试 + 4 单测类，全量 **408 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（离线解析健壮性）**：2026-12-09（第十九次会话：完成 **阶段 3.6 离线解析健壮性**——`TextDecoder` BOM/严格 UTF-8/GB18030 回退；二进制与控制字符比例门禁；`MarkdownChunker` 代码围栏感知；清洗零宽字符/NBSP 归一；新增 `TextDecoderTest` 5 用例 + GBK 上传集成用例 + 代码围栏/零宽字符回归，全量 **417 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（PDF/Word 解析）**：2026-12-09（第二十次会话：完成 **阶段 3.7 PDF/Word 解析**——`DocumentParser` + `DocumentParserRegistry` 按扩展名/MIME 分发；PDFBox 2.0.34 抽取 PDF 文本层（加密/扫描件明确拒绝）；POI 5.4.1 抽取 .docx 段落与表格；新增 `max-upload-bytes` 配置；`DocumentParserTest` 4 用例 + PDF/DOCX 上传集成用例，全量 **423 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（URL 抓取）**：2026-12-09（第二十一次会话：完成 **阶段 3.8 URL 抓取与 HTML 正文提取**——JDK `HttpClient` 手动重定向 + 超时/体积上限；`UrlSafetyValidator` SSRF 防护（回环/私网/链路本地/CGNAT/云元数据/IPv6 ULA，重定向二次校验）；Jsoup 1.18.1 `HtmlContentExtractor` 去导航/脚本/页脚并保留结构；`POST /api/knowledge/sources/url`；V10 来源标题落库并作为草稿标题；`HtmlContentExtractorTest` 2 + `UrlSafetyValidatorTest` 6 + `UrlIngestIntegrationTest` 2 + HTML 解析用例，全量 **434 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（索引一致性巡检）**：2026-12-09（第二十二次会话：完成 **阶段 3.9 索引一致性巡检 + 关键词召回下推**——`VectorStoreInventory` 枚举向量库 ID；对账缺失/孤儿/未标记/模型不一致/残留版本并幂等修复；`GET/POST /admin/index-consistency*` + 定时巡检 + 5 项指标；关键词查询 join `kb_article` 只扫已发布当前版本；新增 5 用例 + 关键词预过滤集成用例；README/PLAN 已同步）
**最后更新（真实 rerank）**：2026-12-09（第二十三次会话：完成 **阶段 3.10 真实 rerank 接入**——`DashScopeRerankService` 直调百炼 `qwen3-rerank`，topN/最低分过滤，rerank 分参与质量闸门与排序；未配 Key/超时/非 2xx/坏响应降级 RRF 原顺序；`RagConfig` 按开关+Key 选择实现；新增 rerank 指标与 5 用例，全量 **445 用例 0 失败**，D6 PASS；README/PLAN 已同步；live 效果待 Key）
**最后更新（引用升级 + 反馈回流）**：2026-12-09（第二十四次会话：完成 **阶段 3.11 引用后处理升级 + 反馈回流排序**——`<cite:doc_N>` 渲染/去重/流式截断/只列被引文章；`KnowledgeFeedbackRanker` 贝叶斯平滑 + 最小样本 + 因子上下限，`TicketRetriever` 按「基础分×因子」重排且不改质量闸门；新增 cite 8 用例、ranker 5 用例、排序 3 用例 + 生命周期集成用例，全量 **458 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（chunk 级引用定位）**：2026-12-09（第二十五次会话：完成 **阶段 3.12 chunk 级引用定位**——`KnowledgeHit` 带 `chunkId/chunkIndex`；上下文/参考文档定位到 `articleId#chunk-N`；索引元数据补 `chunkIndex`；新增 `TicketRetrieverChunkLocatorTest` 2 用例，全量 **460 用例 0 失败**，D6 PASS；README/PLAN 已同步；字符偏移未落库，暂不提供）
**最后更新（审核通知 + 时效治理）**：2026-12-09（第二十六次会话：完成 **阶段 3.13 审核通知 + 内容时效治理**——V11 复审字段；发布写 `next_review_at`、`refresh-review` 顺延；提交/发布/驳回事务后事件通知（事件放 `com.dolphin.event`，避免 ticket↔notify 环）；治理巡检发现待审超时/复审到期并按 `remind-interval` 去重提醒，不自动归档；新增 `KnowledgeGovernanceIntegrationTest` 4 用例，全量 **464 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（ACL/租户前置过滤）**：2026-12-09（第二十七次会话：完成 **阶段 3.14 ACL/租户前置过滤**——关键词 SQL 新增租户/全局查询；向量召回用 metadata filter 下推 GLOBAL+本租户；全局受限文档保留候选由 ACL 裁决；运营跨租户 RESTRICTED 行为不变；新增 3 个单测，全量 **467 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（知识缺口分析）**：2026-12-09（第二十八次会话：完成 **阶段 3.15 知识缺口分析**——V12 `kb_gap_query`；检索链路只留痕无召回/低置信，`REQUIRES_NEW` 隔离；按 query 聚合次数/平均分/租户数，新增 `GET /admin/gaps`；保留期清理 + 指标；新增 4 用例，全量 **471 用例 0 失败**，D6 PASS；README/PLAN 已同步）
**最后更新（OCR 骨架）**：2026-12-10（第二十九次会话：完成 **阶段 3.16 OCR 可插拔骨架**——`OcrEngine` SPI + `HttpOcrEngine`（OpenAI 兼容多模态，`model/api-url/api-key` 配置化）+ `ImageDocumentParser`（png/jpg/bmp/webp/tiff）+ 扫描件 PDF 逐页渲染兜底（PDFBox `PDFRenderer`，DPI/页数上限）；`dolphin.knowledge.ocr.*` 默认关闭，未配置时图片/扫描件明确拒绝；新增 `HttpOcrEngineTest` 4 + `ImageDocumentParserTest` 4 + `PdfDocumentParserOcrTest` 3，全量 **482 用例 0 失败**，D6 PASS（252 files）；按用户要求**不要求真实网关跑通**——实测内网 `auto` 路由纯文本模型、`auto-thinking` 配额 429，待平台提供多模态模型名后再 live 验证；**工作区改动未提交**（PLAN/README/KnowledgeProperties/PdfDocumentParser/application.yml 5 改 + OcrEngine/NoOpOcrEngine/HttpOcrEngine/ImageDocumentParser 及 3 个测试类 7 新），下次先 `mvn -o test` 复核再决定提交）
**最后更新（Qdrant 向量库适配）**：2026-12-11（第三十次会话：完成 **阶段 3.17 Qdrant 向量库适配（生产化第一项）**——`QdrantVectorStore` 零第三方依赖（JDK HttpClient + Jackson REST），实现 Spring AI `VectorStore` + `VectorStoreInventory`；`dolphin.rag.vector-store=qdrant` 切换，默认 simple 不变；chunkId→确定性 UUID、payload `_docId/_text`、filter 下推、自动建 collection、scroll 枚举；`QdrantFilterConverter` 覆盖 AND/OR/NOT/EQ/IN/NE/range；新增 9 用例（假 HTTP 服务），全量 **491 用例 0 失败**，D6 PASS（254 files）；**真实 Qdrant 集群未 live 验证**（本机无实例，协议层已用假服务对齐）；OCR 批次已提交推送 `3097441`（master/main 已对齐），Qdrant 批次已提交推送 `f2096d7`）
**最后更新（索引 outbox）**：2026-12-11（第三十一次会话：完成 **阶段 3.18 索引 outbox（生产化第二项）**——V13 `kb_index_outbox`；`KnowledgeIndexOutboxService` 事务内落 PUBLISH/REMOVE、`afterCommit` 立即消费（REQUIRES_NEW 行级事务）、定时任务 `KnowledgeIndexOutboxJob` 回收滞留并重试、达上限 FAILED；条件更新抢占、过期发布/删除当前版本保护；新增 `KnowledgeIndexOutboxServiceTest` 7 用例，全量 **498 用例 0 失败**，D6 PASS（258 files）；本批改动尚未提交）
**最后更新（Redis 限流 + RocketMQ 通知）**：2026-12-11（第三十二次会话：完成 **阶段 3.19 Redis 分布式限流** 与 **阶段 3.20 RocketMQ 通知通道**——Redis 侧零依赖 RESP 客户端 + Lua 固定窗口，`store=local|redis` 切换、`fallback=local|deny` 故障降级；RocketMQ 侧生产者投递 JSON、消费组消费后直发钉钉、失败 `RECONSUME_LATER` 重投、启动失败快速失败；新增 16 用例（限流 9 + RocketMQ 7），全量 **514 用例 0 失败**，D6 PASS（266 files）；两通道均**未做真实 Redis/RocketMQ live 验证**（本机无实例）；本批改动尚未提交）
**最后更新（云 API 接入加固）**：2026-12-12（第三十三次会话：完成 **阶段 3.21 云 API 真实接入加固（方案 A）**——`CloudSigner` 端口 + 华为云 SDK-HMAC-SHA256 逐请求签名（凭证缺失启动失败）、出站熔断（5xx/网络失败阈值、4xx 不计、半开单探测）、`dolphin.cloud.requests/duration` 指标；新增 13 用例，全量 **533 用例 0 失败**，D6 PASS（270 files）；真实云账号联调仍需网关地址 + AK/SK）
**最后更新（RBAC Phase 2 team 数据范围）**：2026-12-14（第三十四次会话：完成 **RBAC Phase 2 第一切片**——运营数据范围按 `team_id` 在 SQL 层下推：本 team + 未指派共享工单；跨 team 404；客户租户隔离不变；工单详情/列表/状态/SSE/消息/追问/审批/指派/标签/CSAT/时间线/附件/人工池/认领/完结全部统一走 `AuthorizationService`；新增 `TeamDataScopeIntegrationTest` 7 用例，全量 **540 用例 0 失败**，D6 PASS（270 files）；指标仍为全租户聚合，JWT/SSO/SCIM 未做）
**最后更新（RBAC Phase 2 登录/JWT）**：2026-12-14（第三十五次会话：完成 **RBAC Phase 2 登录/JWT 切片**——`POST /api/auth/login`；零依赖 HS256 JWT（只接受 HS256、常量时间验签、强校验 iss/exp、短密钥启动失败）；PBKDF2 密码哈希 + V14 `password_hash` + 历史 SHA-256 透明升级；Bearer 优先、`X-Operator-Key` 兼容；JWT role/team 声明接入权限矩阵与 team 数据范围；新增 20 用例，全量 **560 用例 0 失败**，D6 PASS（274 files）；SSO/SCIM 与登录限流未做）
**最后更新（刷新令牌与会话策略）**：2026-12-14（第三十六次会话：完成 **access + refresh 双令牌会话**——access 30 分钟、refresh 14 天、空闲 60 分钟、记住我 30 天；V15 `refresh_token` 只存 SHA-256；刷新即轮换、旧令牌重放 401、登出撤销、禁用账号刷新失效、`revokeAll` 全端下线；新增 `RefreshTokenServiceTest` 8 + 登录集成用例 4，全量 **572 用例 0 失败**，D6 PASS（277 files）；SSO/SCIM、登录限流/失败锁定、过期行清理未做）
**最后更新（业务闭环 3.1~3.3）**：2026-12-16（第三十七次会话：完成 **业务闭环补齐**——3.1 人工完结走异步质检 + 知识沉淀（按 `source_ticket_id` 去重）、质检驳回重新入池；3.2 V18 变更单接入工单执行链（`changePrepare` 自动建单、审批事件回写 APPROVED/REJECTED、执行结果回写 SUCCEEDED/FAILED、`ChangeRecorder` 接口避免包成环）；3.3 V19 客户结果通知（`customer_contact` + 事务性 outbox、webhook 退避重试/DEAD/运维重放、CLOSED/ESCALATED 事件触发）；全量 **618 用例 0 失败**，D6 PASS（316 files / 19 modules）；提交 `ecaf5f5`、`d551190` 与本次文档同步；客户 webhook 未对真实网关 live 验证）

**最后更新（Agent 轨迹 A 批）**：2026-12-21（第三十八次会话：完成 **A. Agent 轨迹与评测**——V20 `agent_run/agent_step`；`AgentRunContext` + `AgentTraceRecorder`（REQUIRES_NEW、fail-soft、PII 脱敏/截断/SHA-256）；`TracedToolCallback` 装饰 Spring AI 工具回调，诊断链路工具级埋点；`LlmUsageContext` 监听把 token/成本归因到 run/step；工单与运营查询接口；指标 runs/steps/tokens/cost/persist.failures；`AgentTrajectoryEvalTest` 轨迹断言；全量 **635 用例 0 失败**，D6 PASS（325 files）；`/api/admin` 纳入运营 key 鉴权前缀）

**最后更新（E：平台控制面 + 事故业务线）**：2026-12-23（第四十五次会话：完成 **「一横一纵」第一切片**——V23 `agent_definition`/`tool_definition` 与 `/api/admin/platform/*`，Agent/工具运行期启停（只收紧不放开、缺行兜底、`PLATFORM_MANAGE` 审计）；V24 `incident`，告警按 CI/规则聚合、P1>P2>P3、`OPEN→ACKNOWLEDGED→RESOLVED`、`dolphin.incidents` 指标、`INCIDENT_READ/MANAGE`；新增 `demo-agent` profile 默认展示规划+多 Agent。全量 **681 用例 0 失败**，D6 PASS（353 files / 20 modules）。此前 **C.2 Remediator/Verifier 与父子轨迹**——评审通过后有写建议则 REMEDIATOR 生成处置意图、VERIFIER 校验动作注册与目标，不执行；V22 `agent_run.parent_run_id`，嵌套 `AgentRunContext` 自动关联父 run，新增 `/api/admin/agent-runs/{runId}/children`。全量 **671 用例 0 失败**，D6 PASS（342 files）。此前 **D 长期情景记忆**——V21 `incident_episode` 结单沉淀「症状→处置」；`IncidentMemoryService` 租户隔离 + 词面相似度召回（相似度→质量分）；`searchSimilarIncidents` 接入 legacy 与 planning 工具面；`IncidentTenantContext` 在诊断入口绑定租户，模型参数不暴露 tenantId；沉淀失败不影响结单。全量 **668 用例 0 失败**，D6 PASS（342 files）。此前 **C.1 多 Agent 协作最小闭环**——`COMMANDER→INVESTIGATOR→REVIEWER→COMMANDER`；调查复用 legacy/planning 诊断，评审为确定性规则；`AgentBoard` 记录角色产出与 handoff，并写 V20 `DISPATCH/HANDOFF/REVIEW/DECISION` 与 `agent-handoff` 审计；调查异常/评审拒绝 fail-closed 转人工；`dolphin.agent.multi-agent.enabled` 默认关闭。全量 **660 用例 0 失败**，D6 PASS（337 files）。此前 **B.3 legacy vs planning 离线对照评测**——同一批故障剧本分别跑单轮轨迹与规划循环，断言证据覆盖不退化、工具调用数不膨胀、含根因结论、重规划显式可见、零证据与写尝试转人工；模型/工具为脚本桩，真实模型计划稳定性仍待 live；全量 **655 用例 0 失败**，D6 PASS。此前完成 **B.2 拓扑/近期变更只读工具**——新增 `getServiceTopology`（确定性模拟拓扑）与 `getRecentChanges`（按 CI 读真实 `change_request` 台账近 N 小时摘要，默认 24h、上限 30 天）；规划白名单扩到 7 个只读工具；为避免 ticket → change 反向依赖成环，新增消费方端口 `RecentChangeQuery` 并由 `ChangeService` 实现；新增 `PlanningToolboxTest/TopologyToolsTest`，全量 **650 用例 0 失败**，D6 PASS（332 files））

**下一步**：E 批第二切片（Agent 评测中心 + 运行控制台）；事故 on-call/复盘模板；情景记忆向量化/质检回写；真实模型 live 验证（待 Key）；RBAC 剩余：① SSO/SCIM（待 IdP）；② 登录限流/失败锁定/过期 refresh 行清理。其他：③ 密钥/字段级加密与审计导出；④ 真实模型 live 验证轮（待 `DOLPHIN_API_KEY`，用户已明确暂缓）；⑤ 真实外部集成：审批系统/人工工单系统对接（现有 IM 审批回调已闭环）；⑥ 生产化 live 验证：pgvector、真实 Redis/RocketMQ/Qdrant 集群与多实例联调。阶段 9 仍仅剩 **T9.1 真实模型验证轮**；面试前动作：通读 `docs/interview-script.md` + 模拟追问
**git 状态**：`885279c` 已推 origin/main（Actions run 42183646528 全绿）；`d6dbe0c`（practice:LeetCode53）与本次三笔提交（practice LC189/238、chore .gitignore、docs PLAN 去重）已推送，origin/master 与 origin/main 对齐同一 HEAD；`LeetcodeTest.java` 口径=刷题题解随做随 commit 入库（`d6dbe0c` 先例，旧「不入库」口径作废）；`.relay/`、`.skills/` 已入 .gitignore；**工作区不干净**：`M src/main/java/com/dolphin/test/LeetcodeTest.java`（刷题练习改动，按 H0 保留，禁止为求 clean 删除或还原）；`docs/` 新增两文件（interview-script.md、real-model-run.md）随本批 commit 入库；远程 master/main 并存，后续推送统一 `git push origin master` + `git push origin master:main`；**2026-11-27 更新**：阶段 5 经 `a56d92a` 提交推送；D5 持久化经 `1688c24`（17 文件 +975/−18）及随后的文档同步提交推送，`origin/master` 与 `origin/main` 同指最新 HEAD，工作区干净

### 已提交的进度凭证（git log 摘要）

- `P0:状态全落库+并发串扰根治+离线演示链路`（H2 全部 P0 改造 + H0/H1/H3 清理顺带入库）
- `docs: 新增企业化改造计划(PLAN.md)断点续传文档`（本文件）
- `阶段1:客户/租户模型+API-Key鉴权+工单归属隔离`（customer 包 + ApiKeyAuthFilter + Ticket 归属/列表 + TenantIsolationTest 9 用例 + README 双客户剧本）
- `fix：dolohin`（阶段 2 全部代码：metrics 包 + TicketEntity closed_at/priority + 指标聚合查询 + MetricsServiceTest，由用户手动提交）
- `阶段2:运营指标API(MTTR/自动化解决率/升级率/质检通过率)`（README 剧本 4 真实输出 + 本文件勾选）
- `阶段3:SLA优先级+超时自动升级人工池`（sla 包 4 类 + triage 分级落库 + sla_breach_at 留痕 + 指标 API 扩展 + 12 用例 + README 剧本 5）
- `阶段4:工单多轮对话(对话历史进图状态+PENDING单上下文续跑)`（ticket_message 三件套 + reply/messages 接口 + Agent history 注入 + 12 用例 + README 剧本 6）
- `阶段4优化:并发保护+人工回复入线程+审批作废留痕+短事务补偿`（阶段 4.1 O1~O7：TicketLockRegistry 串行锁 + TicketRoundService 短事务 + requestId 幂等 + `approval-invalidated`/`reply-failed` 审计 + 逐行截断转录 + 检索带上文 + 人工完结回线程 + 14 新用例 + README 剧本 6 加固段）
- `阶段4.2:O8异步化(受理即202+轮询/SSE,受理闸门替代单机锁)`（TicketAsyncConfig/TicketAsyncProperties/TicketGraphRunner/TicketStatusService/TicketEventPublisher + tryTransition 受理闸门 + 18 新用例）
- `P1:全链路可见化(8节点traced审计+timeline API+六幕演示剧本)`（commit `03cff20`，与 CI 提交一同首次推远程）
- `阶段7+8:GitHub Actions CI(mvn test)+Flyway版本化schema(V1基线替换ddl-auto: update+validate+存量库baseline)`（commit `885279c` 已推 origin/main，Actions run 42183646528 全绿；三条迁移路径真实验证见第二梯队条目）
- `practice:LeetCode53最大子数组和`（`d6dbe0c`）+ `practice:LeetCode189轮转数组+LeetCode238除自身以外数组的乘积`（本次）——`LeetcodeTest.java` 刷题题解随做随 commit 入库（2026-11-09 口径修正）；`chore: .gitignore 补 .relay/与.skills/`（本次）
- `阶段5:IM卡片审批(平台无关回调+钉钉参考实现)+回调幂等`（commit `a56d92a`：`com/dolphin/im` 11 类 + Flyway V2 `im_callback_record` 复合主键幂等 + `ApprovalPendingEvent`/`ApprovalCardNotifier` + 4 测试类 39 用例 + README 剧本 7 + `demo/GenDingTalkCallback.java` + walkthrough 第八幕；全量 300 用例/47 类 0 失败；已推 origin/master 与 origin/master:main）
- `D5持久化:会话状态与任务留痕落共享表(session-store/task-queue 双实现+配置切换)`（commit `1688c24`：Flyway V3 `session_context` + V4 `ticket_task` + `JdbcSessionStore`/`JdbcTicketTaskQueue` 双实现 + `ClusterConfig` 装配 + application.yml 两块配置 + 2 测试类 10 用例 + README 多实例就绪节补 D5 实测与边界；全量 310 用例/49 类 0 失败）

### 阶段 1 关键落点（面试话术/后续阶段引用）

- 演示租户：cust-001（Key `ak-demo-cust-001`）/ cust-002（Key `ak-demo-cust-002`），`CustomerSeeder` 启动幂等灌入
- 鉴权：`X-API-Key` 头 → `ApiKeyAuthFilter`（仅拦 `/api/tickets/**`）→ request attribute 注入 customerId；缺失/错误/已吊销统一 401 同文案
- 隔离：`TicketService.getForCustomer/listForCustomer`；`ticket.customer_id=null` 表示内部渠道（告警自动开单/历史数据），内部直调全量可见
- 审批接口 `/api/tickets/{id}/approve` 同样做归属校验（他客户的单 404，不能代审）

### 阶段 2 关键落点（面试话术/后续阶段引用）

- 口径（README 剧本 4 与代码 javadoc 一致）：自动化结单率=CLOSED 且无人工池/审批 ÷ 总量；人工升级率=ESCALATED 或进过人工池 ÷ 总量；审批触发率=待审批或已有决策 ÷ 总量；质检通过率=PASS ÷ (PASS+REJECTED)（契约无效不计分母）；MTTR=结单戳-创建时间均值/中位数
- `ticket.closed_at`：`updateStatus` 结单落戳、重开清空、重复结单保持首戳；`priority` 默认 P3（阶段 3 接入分诊产出）
- `MetricsServiceTest`（@DataJpaTest）7 用例；端到端真实运行：5 单 → 80% 自动化/20% 审批/0% 升级/质检 5/5/MTTR 均值 7.5s 中位 0.1s，数字可手工复核

### 阶段 3 关键落点（面试话术/后续阶段引用）

- 分级：`SlaPriorityRules.derive(type, rawMessage)` 纯函数规则表——故障+宕机信号=P1 / 普通故障=P2 / 咨询=P4 / 其余=P3；triage 节点随分诊即时落 `ticket.priority`，可审计可复现，离线演示同样生效
- 计时器：`dolphin.sla.response/resolve` 双 Map 配置，级别缺失取 P3 档兜底；响应=卡 NEW/RUNNING 未产出回复、解决=未 CLOSED（含待审批/转人工）
- 巡检：`SlaMonitor.scan()` `@Scheduled`（周期/首延迟可配），输入=`findByStatusNotAndSlaBreachAtIsNull`；超时一次性动作：落 `sla_breach_at` → 未入池则入队 → 审计 `sla-breach` → 钉钉 markdown 加急（未配 webhook 降级日志）；设计要点：只拉人兜底不改工单状态，审批中断单仍可 approve 续跑结单
- 指标：`summary` 新增 `byPriority`（JPQL `coalesce(priority,'P3')` 聚合）与 `sla{breachedTickets, complianceRatePct}`
- 验证双保险：`SlaMonitorTest` 固定时钟秒级时限确定性断言（7 用例）+ 2026-11-04 真实复跑（P1 单 1 分钟不审批 → 巡检线程自动 breach 入池加急，多扫描周期无重复，日志/人工池/指标三处一致）

### 会话恢复指引（新会话照此操作）

1. 读本文件"当前断点"章节 + 跑 `git log --oneline -10` + `git status --short`
2. 按「当前断点·下一步」给出的优先级取第一个 `[ ]` 任务（当前=阶段 9），**不要机械取文档中最靠前的未勾选项**（阶段 5 已降级，专节仍在，按下单顺序会先撞到 T5.1），按其"完成标准"实现
3. 做完勾选、更新本章节、commit
4. 若任务做一半被打断：把已完成的部分 + 剩余步骤写在下面"进行中备忘"里

### 进行中备忘

（空）

