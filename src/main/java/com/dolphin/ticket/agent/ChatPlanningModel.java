package com.dolphin.ticket.agent;

import com.dolphin.llm.LlmGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 规划式诊断的 ChatClient 实现:每次阶段一次模型调用,严格解析 JSON 契约。
 *
 * <p>模型不直接调用工具——工具执行由 {@link PlanningDiagnosisAgent} 的确定性循环完成,
 * 这里只负责"提出计划/解释观测/重规划/综合结论"。
 */
@Component
public class ChatPlanningModel implements PlanningModel {

    private final ChatClient chatClient;
    private final LlmGuard llmGuard;
    private final ObjectMapper objectMapper;
    private final String planPrompt;
    private final String observePrompt;
    private final String synthesizePrompt;

    public ChatPlanningModel(ChatClient.Builder chatClientBuilder, LlmGuard llmGuard,
                             ObjectMapper objectMapper, PromptLoader promptLoader) {
        this.chatClient = chatClientBuilder.build();
        this.llmGuard = llmGuard;
        this.objectMapper = objectMapper;
        this.planPrompt = promptLoader.load("planning-plan.st");
        this.observePrompt = promptLoader.load("planning-observe.st");
        this.synthesizePrompt = promptLoader.load("planning-synthesize.st");
    }

    @Override
    public Plan plan(String context) {
        String raw = call(planPrompt, context, "planning-plan");
        return parsePlan(raw);
    }

    @Override
    public Plan replan(String context, List<Evidence> evidence) {
        String raw = call(planPrompt, context + "\n\n已收集证据:\n" + renderEvidence(evidence),
                "planning-replan");
        return parsePlan(raw);
    }

    @Override
    public Observation observe(String context, PlanStep step, String output) {
        String user = context
                + "\n\n当前步骤: tool=" + step.tool()
                + " args=" + step.args()
                + " purpose=" + step.purpose()
                + "\n工具观测:\n" + output;
        String raw = call(observePrompt, user, "planning-observe");
        try {
            JsonNode node = objectMapper.readTree(extractJson(raw));
            String analysis = node.path("analysis").asText("").trim();
            boolean enough = node.path("enoughEvidence").asBoolean(false);
            boolean replan = node.path("replan").asBoolean(false);
            return new Observation(analysis, enough, replan);
        } catch (Exception e) {
            throw new IllegalStateException("观察结果不是合法 JSON: " + raw, e);
        }
    }

    @Override
    public String synthesize(String context, List<Evidence> evidence) {
        String user = context + "\n\n全部证据:\n" + renderEvidence(evidence);
        return call(synthesizePrompt, user, "planning-synthesize");
    }

    private String call(String system, String user, String action) {
        String content = llmGuard.call(() -> chatClient.prompt()
                .system(system)
                .user(user)
                .call()
                .content(), action);
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("模型返回空内容: " + action);
        }
        return content;
    }

    private Plan parsePlan(String raw) {
        try {
            JsonNode node = objectMapper.readTree(extractJson(raw));
            List<String> hypotheses = new ArrayList<>();
            node.path("hypotheses").forEach(n -> hypotheses.add(n.asText()));
            List<PlanStep> steps = new ArrayList<>();
            for (JsonNode stepNode : node.path("steps")) {
                String tool = stepNode.path("tool").asText("").trim();
                if (tool.isEmpty()) {
                    throw new IllegalStateException("计划步骤缺少 tool");
                }
                Map<String, String> args = new LinkedHashMap<>();
                stepNode.path("args").fields().forEachRemaining(e -> args.put(e.getKey(), e.getValue().asText()));
                steps.add(new PlanStep(tool, args, stepNode.path("purpose").asText("")));
            }
            return new Plan(hypotheses, steps, node.path("stopCriteria").asText(""));
        } catch (Exception e) {
            throw new IllegalStateException("诊断计划不是合法 JSON: " + raw, e);
        }
    }

    /** 兼容模型偶尔包 markdown 代码块 */
    static String extractJson(String raw) {
        String text = raw == null ? "" : raw.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }

    private static String renderEvidence(List<Evidence> evidence) {
        return evidence.stream()
                .map(e -> "- tool=" + e.tool() + " args=" + e.args()
                        + "\n  observation=" + e.output()
                        + "\n  analysis=" + e.analysis()
                        + " enough=" + e.enoughEvidence())
                .collect(Collectors.joining("\n"));
    }
}
