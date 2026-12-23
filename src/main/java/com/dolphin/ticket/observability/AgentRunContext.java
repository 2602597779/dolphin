package com.dolphin.ticket.observability;

import com.dolphin.llm.LlmUsageContext;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 一次 Agent 任务的线程级轨迹上下文。
 *
 * <p>用法:{@code try (var run = AgentRunContext.start(...)) { ... }}；
 * 工具调用经 {@link #traceTool} 自动埋点;模型 usage 经 {@link LlmUsageContext} 监听归因。
 * 没有上下文时所有埋点为空操作,不影响业务。
 */
public final class AgentRunContext implements AutoCloseable {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_ESCALATED = "ESCALATED";
    public static final String STATUS_BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED";
    public static final String STATUS_ABORTED = "ABORTED";

    private static final ThreadLocal<AgentRunContext> CURRENT = new ThreadLocal<>();

    private final AgentTraceRecorder recorder;
    private final String runId;
    private final long startedNanos;
    private final AgentRunContext previous;
    private Consumer<LlmUsageContext.Usage> previousUsageListener;
    private boolean usageListenerInstalled;

    private int stepNo;
    private int promptTokens;
    private int completionTokens;
    private boolean finished;

    private AgentRunContext(AgentTraceRecorder recorder, String runId, AgentRunContext previous) {
        this.recorder = recorder;
        this.runId = runId;
        this.previous = previous;
        this.startedNanos = System.nanoTime();
    }

    /** 开启一次 run 并设为当前上下文 */
    public static AgentRunContext start(AgentTraceRecorder recorder, String agentName,
                                        String ticketId, String tenantId, String goal, String mode) {
        AgentRunContext previous = CURRENT.get();
        String runId = recorder == null ? null
                : recorder.startRun(agentName, ticketId, tenantId, goal, mode);
        if (runId != null && previous != null && previous.runId() != null) {
            recorder.linkParent(runId, previous.runId());
        }
        AgentRunContext context = new AgentRunContext(recorder, runId, previous);
        CURRENT.set(context);
        if (recorder != null && runId != null) {
            Consumer<LlmUsageContext.Usage> listener = usage -> {
                context.promptTokens += Math.max(0, usage.promptTokens());
                context.completionTokens += Math.max(0, usage.completionTokens());
                recorder.recordUsage(runId, usage.promptTokens(), usage.completionTokens(), usage.cost());
            };
            context.previousUsageListener = LlmUsageContext.setUsageListener(listener);
            context.usageListenerInstalled = true;
        }
        return context;
    }

    /** 当前线程上下文;无则返回 null */
    public static AgentRunContext current() {
        return CURRENT.get();
    }

    /** 工具调用统一埋点:无上下文时直接执行;有上下文时记录耗时/输入输出/异常 */
    public static <T> T traceTool(String toolName, Object input, Supplier<T> action) {
        AgentRunContext context = CURRENT.get();
        return context == null ? action.get() : context.tool(toolName, input, action);
    }

    public String runId() {
        return runId;
    }

    /** 本 run 已消耗 token(仅统计带 usage 的模型调用) */
    public int totalTokens() {
        return promptTokens + completionTokens;
    }

    /** 本 run 已耗时(毫秒) */
    public long elapsedMillis() {
        return elapsedMs(startedNanos);
    }

    /** 记录一个带工具名的阶段步骤(如 ACT 选择某工具) */
    public void phaseStep(String phase, String toolName, String input, String output, String status) {
        if (recorder == null || runId == null) {
            return;
        }
        stepNo++;
        recorder.appendStep(runId, stepNo, phase, toolName, input, output,
                status == null ? "OK" : status, null, 0L);
    }

    /** 记录一个非工具步骤(PLAN/OBSERVE/REPLAN/SYNTHESIZE/REVIEW) */
    public void step(String phase, String input, String output, String status) {
        step(phase, input, output, status, null);
    }

    /** 记录一个非工具步骤;失败不抛异常 */
    public void step(String phase, String input, String output, String status, String error) {
        if (recorder == null || runId == null) {
            return;
        }
        stepNo++;
        recorder.appendStep(runId, stepNo, phase, null, input, output,
                status == null ? "OK" : status, error, 0L);
    }

    /** 执行并记录一次工具调用;异常记录 ERROR 后原样抛出 */
    public <T> T tool(String toolName, Object input, Supplier<T> action) {
        if (recorder == null || runId == null) {
            return action.get();
        }
        long start = System.nanoTime();
        stepNo++;
        int currentStep = stepNo;
        try {
            T result = action.get();
            recorder.appendStep(runId, currentStep, "TOOL", toolName, inputOf(input),
                    summarizeValue(result), "OK", null, elapsedMs(start));
            return result;
        } catch (RuntimeException e) {
            recorder.appendStep(runId, currentStep, "TOOL", toolName, inputOf(input),
                    null, "ERROR", e.toString(), elapsedMs(start));
            throw e;
        }
    }

    /** 结束 run;幂等 */
    public void finish(String status, String stopReason, Double confidence) {
        if (finished) {
            return;
        }
        finished = true;
        if (recorder != null && runId != null) {
            recorder.finishRun(runId, status, stopReason, confidence, elapsedMs(startedNanos));
        }
    }

    @Override
    public void close() {
        if (!finished) {
            finish(STATUS_ABORTED, "context-closed", null);
        }
        if (usageListenerInstalled) {
            LlmUsageContext.restoreUsageListener(previousUsageListener);
        }
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    private static String inputOf(Object input) {
        return input == null ? null : String.valueOf(input);
    }

    private static String summarizeValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
