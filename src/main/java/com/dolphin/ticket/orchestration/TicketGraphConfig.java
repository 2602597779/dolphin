package com.dolphin.ticket.orchestration;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.dolphin.ticket.agent.DiagnosisAgent;
import com.dolphin.ticket.agent.KbAnswerAgent;
import com.dolphin.ticket.agent.ReplyAgent;
import com.dolphin.ticket.agent.TriageAgent;
import com.dolphin.ticket.action.ActionExecutor;
import com.dolphin.ticket.action.ActionProposal;
import com.dolphin.ticket.action.ActionRegistry;
import com.dolphin.ticket.action.ChangeRecorder;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.knowledge.KnowledgeArticleService;
import com.dolphin.ticket.rag.GroundednessChecker;
import com.dolphin.ticket.rag.TicketRetriever;
import com.dolphin.ticket.service.ApprovalService;
import com.dolphin.ticket.service.ConversationService;
import com.dolphin.ticket.service.TicketService;
import com.dolphin.ticket.orchestration.state.TicketState;
import com.dolphin.sla.SlaPriorityRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;

/**
 * 云服务工单多智能体图编排。
 *
 * <p>流程:START → triage(分诊) → 条件边{咨询→kbAnswer, 故障→diagnosis, 高危/超范围→escalateHuman}
 * → reply(撰写终稿) → 条件边{诊断建议不可信→escalateHuman, 有待执行写操作→approval(人工审批, interruptBefore 中断), 无→followup}
 * → execute(执行写操作+真实验证) → 条件边{验证失败/被拒→escalateHuman, 通过→followup(结单)} → END;escalateHuman → END。
 *
 * <p>HITL(人在回路)实现方式(经运行时探针验证的 graph-core 1.0.0.2 语义):
 * <ul>
 *   <li>CompileConfig.interruptBefore("approval"):首次 invoke 跑到 approval 前停止并落 checkpoint;</li>
 *   <li>审批接口先调 {@link ApprovalService#recordDecision} 记录决策,再 updateState + resume 续跑;</li>
 *   <li>探针发现:节点 action 收到的是 CompiledGraph 共享模板 state,看不到 HumanFeedback/checkpoint
 *       对状态的更新(state.approved 为 null),但某节点返回的 key 对后续节点与条件边可见。
 *       因此 approval 节点从 ApprovalService(按工单号)读取决策并写回 APPROVED key,批准时同步签发
 *       一次性审批令牌;execute 节点从 ApprovalService 取令牌传入 ActionExecutor,门禁凭令牌放行;</li>
 *   <li>checkpoint(DB saver,按 threadId=工单号隔离)充当会话记忆,支撑中断-恢复。</li>
 * </ul>
 *
 * <p>并发根治(P0 阶段二):本配置只暴露 {@link StateGraph} 图定义 bean(无状态,可共享),
 * 编译收敛到 {@link TicketGraphCompiler#compile()}——每请求新建 CompiledGraph,
 * 各请求持有独立模板 state,彻底消除单例 CompiledGraph 共享模板的跨请求串扰。
 */
@Configuration
public class TicketGraphConfig {

    private static final Logger log = LoggerFactory.getLogger(TicketGraphConfig.class);

    /** 节点名常量 */
    public static final String NODE_TRIAGE = "triage";
    public static final String NODE_DIAGNOSIS = "diagnosis";
    public static final String NODE_KB_ANSWER = "kbAnswer";
    public static final String NODE_REPLY = "reply";
    public static final String NODE_CHANGE_PREPARE = "changePrepare";
    public static final String NODE_APPROVAL = "approval";
    public static final String NODE_EXECUTE = "execute";
    public static final String NODE_FOLLOWUP = "followup";
    public static final String NODE_ESCALATE = "escalateHuman";

    @Bean
    public StateGraph ticketStateGraph(TriageAgent triageAgent,
                                       DiagnosisAgent diagnosisAgent,
                                       com.dolphin.ticket.agent.PlanningDiagnosisAgent planningDiagnosisAgent,
                                       com.dolphin.ticket.agent.PlanningProperties planningProperties,
                                       com.dolphin.ticket.agent.multi.MultiAgentCoordinator multiAgentCoordinator,
                                       com.dolphin.ticket.agent.multi.MultiAgentProperties multiAgentProperties,
                                       com.dolphin.ticket.platform.AgentRegistryService agentRegistry,
                                       KbAnswerAgent kbAnswerAgent,
                                       ReplyAgent replyAgent,
                                       TicketRetriever ticketRetriever,
                                       GroundednessChecker groundednessChecker,
                                       TicketService ticketService,
                                       ApprovalService approvalService,
                                       ActionRegistry actionRegistry,
                                       ActionExecutor actionExecutor,
                                       ChangeRecorder changeRecorder,
                                       KnowledgeArticleService knowledgeArticleService,
                                       com.dolphin.ticket.service.HumanTicketPool humanTicketPool,
                                       AuditLogger auditLogger) throws GraphStateException {

        // 状态工厂:注册所有共享 key 的合并策略;序列化器改用 Jackson(默认 Gson 不在 classpath)
        StateGraph graph = new StateGraph(() -> {
            OverAllState state = new OverAllState();
            state.registerKeyAndStrategy(TicketState.keyStrategies());
            return state;
        }, new TicketStateSerializer());

        // ---- 分诊:原始文本 → 分类结果 + SLA 优先级 ----
        graph.addNode(NODE_TRIAGE, node_async(traced(NODE_TRIAGE, auditLogger, approvalService, state -> {
            String raw = TicketState.str(state, TicketState.RAW_MESSAGE, "");
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            Map<String, Object> classification = triageAgent.classify(raw);
            // SLA 优先级:分诊结论 + 原文宕机信号的确定性规则推导(不依赖模型自觉),
            // 随分诊即时落库,支撑 SlaMonitor 超时巡检与指标 API 的优先级分布
            String priority = SlaPriorityRules.derive(
                    String.valueOf(classification.getOrDefault("type", "")), raw);
            classification.put("priority", priority);
            ticketService.updatePriority(ticketId, priority);
            // 工单域分类落库:category=type(故障/咨询),subcategory=product(产品线)
            ticketService.updateClassification(ticketId,
                    String.valueOf(classification.getOrDefault("type", "")),
                    String.valueOf(classification.getOrDefault("product", "")));
            log.debug("[graph] triage 结果: {} priority={}", classification, priority);
            return Map.of(TicketState.CLASSIFICATION, classification);
        })));

        // ---- 故障诊断:挂只读工具产出报告 + 结构化动作建议(PROPOSAL 契约行) ----
        graph.addNode(NODE_DIAGNOSIS, node_async(traced(NODE_DIAGNOSIS, auditLogger, approvalService, state -> {
            String raw = TicketState.str(state, TicketState.RAW_MESSAGE, "");
            Map<String, Object> classification = TicketState.map(state, TicketState.CLASSIFICATION);
            String tenantId = tenantOf(ticketService, state);
            List<String> similar = ticketRetriever.retrieve(retrievalQuery(state, raw), 3, tenantId);
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            String history = TicketState.str(state, TicketState.CONVERSATION_HISTORY, "");
            String similarText = String.join("\n", similar);
            // 情景记忆工具按线程作用域租户查询,模型参数里不暴露 tenantId
            // 注册表只能收紧开关:配置开启但台账停用时回退 legacy
            boolean planningOn = planningProperties.isEnabled()
                    && agentRegistry.isEnabled("planning-diagnosis");
            boolean multiOn = multiAgentProperties.isEnabled()
                    && agentRegistry.isEnabled("multi-agent");
            DiagnosisAgent.DiagnosisOutcome outcome =
                    com.dolphin.ticket.memory.IncidentTenantContext.call(tenantId, () -> {
                        if (multiOn) {
                            return multiAgentCoordinator.diagnose(
                                    planningOn
                                            ? planningDiagnosisAgent::diagnose
                                            : diagnosisAgent::diagnose,
                                    ticketId, tenantId, raw, classification, similarText, history);
                        }
                        if (planningOn) {
                            return planningDiagnosisAgent.diagnose(ticketId, tenantId, raw,
                                    classification, similarText, history);
                        }
                        return diagnosisAgent.diagnose(ticketId, tenantId, raw, classification,
                                similarText, history);
                    });
            Map<String, Object> out = new HashMap<>();
            out.put(TicketState.DIAGNOSIS_REPORT, outcome.report());
            out.put(TicketState.SIMILAR_TICKETS, similar);
            out.put(TicketState.PENDING_ACTION,
                    outcome.proposal() == null ? "" : outcome.proposal().toStateString());
            // 建议不可信(契约缺失/格式非法/低置信度)时置位,回复后路由直接收敛到转人工
            out.put(TicketState.PROPOSAL_INVALID, outcome.proposalInvalid());
            return out;
        })));

        // ---- 知识问答:咨询类工单直接生成答案 ----
        graph.addNode(NODE_KB_ANSWER, node_async(traced(NODE_KB_ANSWER, auditLogger, approvalService, state -> {
            String raw = TicketState.str(state, TicketState.RAW_MESSAGE, "");
            Map<String, Object> classification = TicketState.map(state, TicketState.CLASSIFICATION);
            List<String> similar = ticketRetriever.retrieve(retrievalQuery(state, raw), 3,
                    tenantOf(ticketService, state));
            String answer = kbAnswerAgent.answer(raw, classification, similar,
                    TicketState.str(state, TicketState.CONVERSATION_HISTORY, ""));
            // 确定性支撑度检查:回答里的资源 ID/端口/错误码必须有检索出处;只留痕不改写
            GroundednessChecker.Result groundedness = groundednessChecker.check(answer, similar);
            if (!groundedness.grounded()) {
                auditLogger.log(TicketState.str(state, TicketState.TICKET_ID, ""),
                        "groundedness:unsupported",
                        "facts=" + groundedness.unsupportedFacts()
                                + " coverage=" + groundedness.factCoverage());
            }
            Map<String, Object> out = new HashMap<>();
            out.put(TicketState.REPLY_DRAFT, answer == null ? "" : answer);
            out.put(TicketState.SIMILAR_TICKETS, similar);
            return out;
        })));

        // ---- 回复撰写:把诊断报告/知识答案润色为客户可见终稿 ----
        graph.addNode(NODE_REPLY, node_async(traced(NODE_REPLY, auditLogger, approvalService, state -> {
            String raw = TicketState.str(state, TicketState.RAW_MESSAGE, "");
            Map<String, Object> classification = TicketState.map(state, TicketState.CLASSIFICATION);
            String diagnosisReport = TicketState.str(state, TicketState.DIAGNOSIS_REPORT, "");
            String content = diagnosisReport.isBlank()
                    ? TicketState.str(state, TicketState.REPLY_DRAFT, "")
                    : diagnosisReport;
            String draft = replyAgent.compose(raw, classification, content,
                    TicketState.str(state, TicketState.CONVERSATION_HISTORY, ""));
            return Map.of(TicketState.REPLY_DRAFT, draft == null ? "" : draft);
        })));

        // ---- 变更准备:需审批写操作在进入人工审批前落变更单(执行→验证→回滚链路完整) ----
        graph.addNode(NODE_CHANGE_PREPARE, node_async(traced(NODE_CHANGE_PREPARE, auditLogger,
                approvalService, state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            ActionProposal proposal = ActionProposal.parse(
                    TicketState.str(state, TicketState.PENDING_ACTION, ""));
            if (proposal != null) {
                actionRegistry.get(proposal.action()).ifPresent(desc -> {
                    try {
                        changeRecorder.prepareForAction(ticketId, desc.name(), desc.displayName(),
                                proposal.target(), desc.risk().name(),
                                "由工单 " + ticketId + " 触发:" + desc.displayName()
                                        + " target=" + proposal.target(),
                                "执行未通过时按原配置/原状态回退,并转人工跟进");
                    } catch (Exception e) {
                        // 变更单建单失败不阻断工单审批:执行门禁仍由审批令牌兜底
                        auditLogger.log(ticketId, "change:open-failed", e.toString());
                        log.warn("[graph] 变更单建单失败 ticketId={} action={}: {}",
                                ticketId, proposal.action(), e.getMessage());
                    }
                });
            }
            return Map.of();
        })));

        // ---- 人工审批:interruptBefore 在此节点前中断;恢复后从 ApprovalService 读决策 ----
        graph.addNode(NODE_APPROVAL, node_async(traced(NODE_APPROVAL, auditLogger, approvalService, state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            // 探针发现:此节点看不到 HumanFeedback/checkpoint 写入的 approved,故决策走 ApprovalService
            boolean approved = approvalService.isApproved(ticketId);
            // 批准时签发一次性审批令牌:绑定工单+动作+参数摘要,执行器凭令牌放行(拒绝不签发)
            if (approved) {
                ActionProposal proposal = ActionProposal.parse(
                        TicketState.str(state, TicketState.PENDING_ACTION, ""));
                if (proposal != null) {
                    approvalService.grantToken(ticketId, proposal);
                }
            }
            log.debug("[graph] approval 读取决策 ticketId={} approved={}", ticketId, approved);
            return Map.of(TicketState.APPROVED, approved);
        })));

        // ---- 执行:动作执行器统一管线(白名单→审批令牌门禁→幂等→提交→真实验证) ----
        graph.addNode(NODE_EXECUTE, node_async(traced(NODE_EXECUTE, auditLogger, approvalService, state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            ActionProposal proposal = ActionProposal.parse(TicketState.str(state, TicketState.PENDING_ACTION, ""));
            // 从 ApprovalService 取本工单令牌传入(免审批动作无令牌,传 null 即可)
            String approvalToken = proposal == null ? null : approvalService.peekToken(ticketId);
            ActionExecutor.Result execResult = proposal == null
                    ? null
                    : actionExecutor.execute(ticketId, proposal, approvalToken);
            if (execResult != null) {
                // 变更单随执行结果收口:SUCCESS/SKIPPED→SUCCEEDED,其余→FAILED(无变更单时 no-op)
                boolean success = execResult.status() == ActionExecutor.Status.SUCCESS
                        || execResult.status() == ActionExecutor.Status.SKIPPED;
                try {
                    changeRecorder.recordExecutionResult(ticketId, success, execResult.message());
                } catch (Exception e) {
                    auditLogger.log(ticketId, "change:result-sync-failed", e.toString());
                    log.warn("[graph] 变更执行结果回写失败 ticketId={}: {}", ticketId, e.getMessage());
                }
            }
            return Map.of(
                    TicketState.EXECUTE_RESULT,
                    execResult == null ? "无待执行动作,未执行任何写操作" : execResult.message(),
                    // 终态供条件边分流:VERIFY_FAILED/REJECTED → 转人工,其余 → 结单
                    TicketState.EXECUTE_STATUS,
                    execResult == null ? ActionExecutor.Status.SUCCESS.name() : execResult.status().name());
        })));

        // ---- 结单:汇总最终回复;终态意图写图状态,由异步执行器与终稿原子落库 ----
        graph.addNode(NODE_FOLLOWUP, node_async(traced(NODE_FOLLOWUP, auditLogger, approvalService, state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            String draft = TicketState.str(state, TicketState.REPLY_DRAFT, "");
            String executeResult = TicketState.str(state, TicketState.EXECUTE_RESULT, "");
            String finalReply = executeResult.isBlank() ? draft : draft + "\n\n处理结果:" + executeResult;
            // O8:状态不再此处置 CLOSED——先落状态会让轮询端看到 done=true 却读不到终稿;
            // 终态意图经 FINAL_STATUS 传递,由 TicketGraphRunner 在收尾事务中与终稿一起原子提交
            approvalService.clear(ticketId);
            // 诊断回流:结单结论只沉淀为知识草稿,人工审核通过后才进检索库;
            // 失败仅告警,不影响结单主流程
            try {
                String tenantId = tenantOf(ticketService, state);
                String title = ticketService.get(ticketId)
                        .map(TicketService.Ticket::title)
                        .filter(t -> t != null && !t.isBlank())
                        .orElse("工单 #" + ticketId + " 处理结论");
                knowledgeArticleService.createDraftFromTicket(ticketId, title, finalReply, tenantId);
            } catch (Exception e) {
                log.warn("[graph] 结单结论沉淀知识草稿失败 ticketId={}: {}", ticketId, e.getMessage());
            }
            // 异步质检由执行器在收尾事务提交后调度(先调度会有 REJECT 重开的 ESCALATED
            // 被收尾 CLOSED 覆盖的竞态)
            return Map.of(
                    TicketState.FINAL_REPLY, finalReply,
                    TicketState.FINAL_STATUS, TicketService.STATUS_CLOSED);
        })));

        // ---- 转人工:高危/超范围工单直接升级;写操作验证失败/被拒时携带执行详情升级 ----
        graph.addNode(NODE_ESCALATE, node_async(traced(NODE_ESCALATE, auditLogger, approvalService, state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            ticketService.updateStatus(ticketId, TicketService.STATUS_ESCALATED);
            String executeResult = TicketState.str(state, TicketState.EXECUTE_RESULT, "");
            // 归因:执行未通过 > 建议不可信 > 分诊判定(高危/超范围)
            String classificationType = String.valueOf(TicketState.map(state, TicketState.CLASSIFICATION)
                    .getOrDefault("type", ""));
            String reason = !executeResult.isBlank() ? "处置执行未通过(验证失败或被拒)"
                    : TicketState.bool(state, TicketState.PROPOSAL_INVALID) ? "诊断动作建议不可信"
                    : ("高危".equals(classificationType) || "超范围".equals(classificationType))
                            ? classificationType + "诉求,需人工介入"
                            : "流程收敛到转人工";
            String detail = executeResult.isBlank()
                    ? "原始诉求:" + TicketState.str(state, TicketState.RAW_MESSAGE, "")
                    : executeResult;
            // 落人工队列:专员经 /api/human-tickets 认领/完结
            humanTicketPool.add(ticketId, reason, detail);
            String finalReply = ("该工单已转人工专员处理(已进入人工队列,工单号 %s,原因:%s),请留意后续回复。"
                    .formatted(ticketId, reason))
                    + (executeResult.isBlank() ? "" : "执行与验证详情:" + executeResult);
            return Map.of(TicketState.FINAL_REPLY, finalReply);
        })));

        // ---- 边 ----
        graph.addEdge(StateGraph.START, NODE_TRIAGE);
        // 分诊后按类型路由
        graph.addConditionalEdges(NODE_TRIAGE,
                edge_async(state -> {
                    String type = String.valueOf(TicketState.map(state, TicketState.CLASSIFICATION)
                            .getOrDefault("type", "咨询"));
                    return switch (type) {
                        case "故障" -> "diagnosis";
                        case "高危", "超范围" -> "escalate";
                        default -> "kbAnswer";
                    };
                }),
                Map.of(
                        "kbAnswer", NODE_KB_ANSWER,
                        "diagnosis", NODE_DIAGNOSIS,
                        "escalate", NODE_ESCALATE));
        graph.addEdge(NODE_DIAGNOSIS, NODE_REPLY);
        graph.addEdge(NODE_KB_ANSWER, NODE_REPLY);
        // 回复后四分支:建议不可信→转人工;无动作→结单;需审批动作→approval→execute;免审批动作→直接 execute
        // 审批要求由动作注册表声明决定;未知动作保守进审批兜底(执行阶段会被白名单拒绝并留痕)
        graph.addConditionalEdges(NODE_REPLY,
                edge_async(state -> {
                    // 诊断建议不可信(契约缺失/格式非法/低置信度):失败路径统一收敛到转人工,绝不猜测执行
                    if (TicketState.bool(state, TicketState.PROPOSAL_INVALID)) {
                        return "invalid";
                    }
                    ActionProposal proposal = ActionProposal.parse(
                            TicketState.str(state, TicketState.PENDING_ACTION, ""));
                    if (proposal == null) {
                        return "noAction";
                    }
                    return actionRegistry.get(proposal.action())
                            .map(d -> d.requireApproval() ? "needApproval" : "autoExecute")
                            .orElse("needApproval");
                }),
                Map.of(
                        "needApproval", NODE_CHANGE_PREPARE,
                        "autoExecute", NODE_EXECUTE,
                        "noAction", NODE_FOLLOWUP,
                        "invalid", NODE_ESCALATE));
        // 需审批写操作先落变更单,再进入人工审批中断
        graph.addEdge(NODE_CHANGE_PREPARE, NODE_APPROVAL);
        graph.addEdge(NODE_APPROVAL, NODE_EXECUTE);
        // 执行后按验证终态分流:验证失败/被拒 → 转人工跟进;成功/幂等跳过 → 正常结单
        graph.addConditionalEdges(NODE_EXECUTE,
                edge_async(state -> {
                    String st = TicketState.str(state, TicketState.EXECUTE_STATUS,
                            ActionExecutor.Status.SUCCESS.name());
                    return ActionExecutor.Status.VERIFY_FAILED.name().equals(st)
                            || ActionExecutor.Status.REJECTED.name().equals(st) ? "escalate" : "followup";
                }),
                Map.of("followup", NODE_FOLLOWUP, "escalate", NODE_ESCALATE));
        graph.addEdge(NODE_FOLLOWUP, StateGraph.END);
        graph.addEdge(NODE_ESCALATE, StateGraph.END);

        // 只构建图定义;编译收敛到 TicketGraphCompiler(每请求新建 CompiledGraph,并发根治)
        return graph;
    }

    /** 历史上下文注入检索的预算:约 300 字足够带上"是哪台实例、什么端口、什么报错" */
    private static final int RETRIEVAL_HISTORY_CHARS = 300;

    /**
     * 检索 query(阶段4优化 O6):历史尾部 + 本轮原文。
     *
     * <p>追问常是"那怎么办""还是不行"这类省略句,只用本轮 RAW_MESSAGE 检索会丢掉工单主体,
     * 相似工单/知识召回质量差;拼上历史尾部后,模糊追问仍能匹配到此前的实例、端口、错误码。
     * 历史为空(首轮)时与原行为一致,只检索本轮原文。
     */
    static String retrievalQuery(OverAllState state, String raw) {
        String history = TicketState.str(state, TicketState.CONVERSATION_HISTORY, "");
        if (history.isBlank()) {
            return raw;
        }
        return ConversationService.tail(history, RETRIEVAL_HISTORY_CHARS) + "\n" + raw;
    }

    // ---- 全链路可见化(P1):节点轨迹审计 ----

    /** 审计 detail 上限:超长截断,避免整段诊断报告/终稿灌进审计表 */
    private static final int AUDIT_DETAIL_MAX_CHARS = 200;

    /**
     * 节点轨迹包装:统一记录 {@code graph:<node>:enter|exit|error} 三条审计,不改节点业务逻辑。
     *
     * <p>enter 记输入摘要,exit 记输出摘要 + cost(ms),异常记 error 后原样重抛(不吞异常,
     * 不改变流程语义)。时间线 API 按 audit_log 的 id 升序还原发生顺序,nodePath 由 enter 轨迹去重推导。
     */
    private static NodeAction traced(String node, AuditLogger auditLogger,
                                     ApprovalService approvalService, NodeAction fn) {
        return state -> {
            String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
            long startNanos = System.nanoTime();
            auditLogger.log(ticketId, "graph:" + node + ":enter",
                    truncate(enterDetail(node, state, approvalService)));
            Map<String, Object> out;
            try {
                out = fn.apply(state);
            } catch (Exception e) {
                auditLogger.log(ticketId, "graph:" + node + ":error", truncate(e.toString()));
                throw e;
            }
            long costMs = (System.nanoTime() - startNanos) / 1_000_000;
            auditLogger.log(ticketId, "graph:" + node + ":exit",
                    truncate(exitDetail(node, out) + " cost=" + costMs + "ms"));
            return out;
        };
    }

    /** 各节点 enter 摘要:只取判定链路走向所需的关键输入,严禁敏感信息 */
    private static String enterDetail(String node, OverAllState state, ApprovalService approvalService) {
        String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
        ActionProposal proposal = ActionProposal.parse(TicketState.str(state, TicketState.PENDING_ACTION, ""));
        return switch (node) {
            case NODE_TRIAGE -> "raw=" + head(TicketState.str(state, TicketState.RAW_MESSAGE, ""), 80);
            case NODE_DIAGNOSIS, NODE_KB_ANSWER -> "type=" + classificationValue(state, "type")
                    + " product=" + classificationValue(state, "product");
            case NODE_REPLY -> "proposal=" + (proposal == null ? "无" : proposal.action());
            case NODE_CHANGE_PREPARE -> "action=" + (proposal == null ? "无" : proposal.action())
                    + " target=" + (proposal == null ? "" : proposal.target());
            case NODE_APPROVAL -> "decision=" + (approvalService.hasDecision(ticketId) ? "已记录" : "未记录");
            case NODE_EXECUTE -> "action=" + (proposal == null ? "无" : proposal.action());
            case NODE_FOLLOWUP -> "executeStatus=" + TicketState.str(state, TicketState.EXECUTE_STATUS, "无");
            case NODE_ESCALATE -> "type=" + classificationValue(state, "type")
                    + " executeStatus=" + TicketState.str(state, TicketState.EXECUTE_STATUS, "无");
            default -> "";
        };
    }

    /** 各节点 exit 摘要:关键输出键(长度类只记字符数,不落全文) */
    private static String exitDetail(String node, Map<String, Object> out) {
        return switch (node) {
            case NODE_TRIAGE -> "type=" + asMap(out.get(TicketState.CLASSIFICATION)).getOrDefault("type", "")
                    + " priority=" + asMap(out.get(TicketState.CLASSIFICATION)).getOrDefault("priority", "");
            case NODE_DIAGNOSIS -> "proposal=" + proposalName(out)
                    + " invalid=" + strOf(out, TicketState.PROPOSAL_INVALID)
                    + " reportChars=" + lengthOf(out, TicketState.DIAGNOSIS_REPORT);
            case NODE_KB_ANSWER -> "answerChars=" + lengthOf(out, TicketState.REPLY_DRAFT);
            case NODE_REPLY -> "draftChars=" + lengthOf(out, TicketState.REPLY_DRAFT);
            case NODE_CHANGE_PREPARE -> "changePrepared";
            case NODE_APPROVAL -> "approved=" + strOf(out, TicketState.APPROVED);
            case NODE_EXECUTE -> "executeStatus=" + strOf(out, TicketState.EXECUTE_STATUS);
            case NODE_FOLLOWUP -> "finalStatus=" + strOf(out, TicketState.FINAL_STATUS)
                    + " replyChars=" + lengthOf(out, TicketState.FINAL_REPLY);
            case NODE_ESCALATE -> "escalated replyChars=" + lengthOf(out, TicketState.FINAL_REPLY);
            default -> "";
        };
    }

    private static String classificationValue(OverAllState state, String field) {
        return String.valueOf(TicketState.map(state, TicketState.CLASSIFICATION).getOrDefault(field, ""));
    }

    private static String proposalName(Map<String, Object> out) {
        ActionProposal proposal = ActionProposal.parse(strOf(out, TicketState.PENDING_ACTION));
        return proposal == null ? "无" : proposal.action();
    }

    private static String strOf(Map<String, Object> out, String key) {
        Object value = out.get(key);
        return value == null ? "未知" : String.valueOf(value);
    }

    private static int lengthOf(Map<String, Object> out, String key) {
        Object value = out.get(key);
        return value == null ? 0 : String.valueOf(value).length();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    /** 从工单台账取租户,供知识检索按租户过滤(取不到时只召回全局知识) */
    private static String tenantOf(TicketService ticketService, OverAllState state) {
        String ticketId = TicketState.str(state, TicketState.TICKET_ID, "");
        return ticketService.get(ticketId).map(TicketService.Ticket::customerId).orElse(null);
    }

    /** 取前 N 字(用于原始文本摘要) */
    private static String head(String text, int chars) {
        return text.length() <= chars ? text : text.substring(0, chars) + "…";
    }

    /** detail 统一截断:超 200 字符加省略号 */
    private static String truncate(String detail) {
        return detail.length() <= AUDIT_DETAIL_MAX_CHARS
                ? detail
                : detail.substring(0, AUDIT_DETAIL_MAX_CHARS) + "…";
    }
}
