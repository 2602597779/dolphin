package com.dolphin.ticket.agent;

import java.util.List;
import java.util.Map;

/**
 * 规划式诊断的模型边界:计划、观察、重规划、综合。
 *
 * <p>生产实现走 ChatClient;离线评测注入脚本实现,因此循环本身是确定性的 Java。
 */
public interface PlanningModel {

    Plan plan(String context);

    Observation observe(String context, PlanStep step, String output);

    Plan replan(String context, List<Evidence> evidence);

    String synthesize(String context, List<Evidence> evidence);

    /** 诊断计划 */
    record Plan(List<String> hypotheses, List<PlanStep> steps, String stopCriteria) {
    }

    /** 一个工具步骤 */
    record PlanStep(String tool, Map<String, String> args, String purpose) {
    }

    /** 单步观察结论 */
    record Observation(String analysis, boolean enoughEvidence, boolean replan) {
    }

    /** 已收集证据 */
    record Evidence(String tool, Map<String, String> args, String output,
                    String analysis, boolean enoughEvidence) {
    }
}
