package com.dolphin.ticket.observability;

import com.dolphin.compliance.PiiMasker;
import com.dolphin.ticket.observability.repo.AgentRunEntity;
import com.dolphin.ticket.observability.repo.AgentRunRepository;
import com.dolphin.ticket.observability.repo.AgentStepEntity;
import com.dolphin.ticket.observability.repo.AgentStepRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Agent 轨迹记录:run/step 落库 + 指标。
 *
 * <p>行级 {@code REQUIRES_NEW} 事务,失败只告警不影响 Agent 主流程;
 * 摘要统一 PII 脱敏并截断,完整敏感输入不落库。
 */
@Component
public class AgentTraceRecorder {

    private static final Logger log = LoggerFactory.getLogger(AgentTraceRecorder.class);

    private final AgentRunRepository runRepository;
    private final AgentStepRepository stepRepository;
    private final AgentTraceProperties properties;
    private final MeterRegistry meterRegistry;
    private final TransactionTemplate transactionTemplate;

    public AgentTraceRecorder(AgentRunRepository runRepository, AgentStepRepository stepRepository,
                              AgentTraceProperties properties, MeterRegistry meterRegistry,
                              PlatformTransactionManager transactionManager) {
        this.runRepository = runRepository;
        this.stepRepository = stepRepository;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    /** 开启一次 run;失败返回 null(调用方按无轨迹继续) */
    public String startRun(String agentName, String ticketId, String tenantId, String goal, String mode) {
        if (!enabled()) {
            return null;
        }
        String runId = UUID.randomUUID().toString();
        try {
            transactionTemplate.executeWithoutResult(status -> runRepository.save(
                    new AgentRunEntity(runId, ticketId, tenantId, agentName, mode, goal, Instant.now())));
            return runId;
        } catch (Exception e) {
            fail("start");
            log.warn("[agent-trace] 开启轨迹失败 agent={} ticketId={}: {}", agentName, ticketId, e.getMessage());
            return null;
        }
    }

    /** 关联父 run(多 Agent 协作的子 run);失败只告警 */
    public void linkParent(String runId, String parentRunId) {
        if (!enabled() || runId == null || parentRunId == null) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx -> runRepository.findByRunId(runId)
                    .ifPresent(run -> {
                        run.setParentRunId(parentRunId);
                        runRepository.save(run);
                    }));
        } catch (Exception e) {
            fail("link-parent");
            log.warn("[agent-trace] 关联父轨迹失败 runId={} parent={}: {}", runId, parentRunId,
                    e.getMessage());
        }
    }

    /** 子 run(多 Agent 协作树) */
    public List<RunView> childRuns(String parentRunId) {
        return runRepository.findByParentRunIdOrderByStartedAtAsc(parentRunId).stream()
                .map(this::toView).toList();
    }

    /** 追加一步;失败只告警 */
    public void appendStep(String runId, int stepNo, String phase, String toolName,
                           String input, String output, String status, String error, long latencyMs) {
        if (!enabled() || runId == null) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx -> {
                AgentRunEntity run = runRepository.findByRunId(runId).orElse(null);
                if (run == null) {
                    return;
                }
                stepRepository.save(new AgentStepEntity(runId, stepNo, phase, toolName,
                        summarize(input), summarize(output), digest(input), digest(output),
                        status, truncate(error, 1024), latencyMs, Instant.now()));
                run.setStepCount(run.getStepCount() + 1);
                if ("TOOL".equals(phase)) {
                    run.setToolCallCount(run.getToolCallCount() + 1);
                }
                runRepository.save(run);
            });
            Counter.builder("dolphin.agent.steps")
                    .tag("phase", phase == null ? "unknown" : phase)
                    .register(meterRegistry).increment();
        } catch (Exception e) {
            fail("step");
            log.warn("[agent-trace] 记录轨迹步骤失败 runId={}: {}", runId, e.getMessage());
        }
    }

    /** 把一次模型调用的 usage 归因到 run(及最近一步) */
    public void recordUsage(String runId, int promptTokens, int completionTokens, double cost) {
        if (!enabled() || runId == null) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx -> {
                AgentRunEntity run = runRepository.findByRunId(runId).orElse(null);
                if (run == null) {
                    return;
                }
                run.setPromptTokens(run.getPromptTokens() + Math.max(0, promptTokens));
                run.setCompletionTokens(run.getCompletionTokens() + Math.max(0, completionTokens));
                run.setCost(run.getCost() + Math.max(0, cost));
                runRepository.save(run);
                stepRepository.findTopByRunIdOrderByStepNoDesc(runId).ifPresent(step -> {
                    step.addUsage(Math.max(0, promptTokens), Math.max(0, completionTokens), Math.max(0, cost));
                    stepRepository.save(step);
                });
            });
            Counter.builder("dolphin.agent.tokens").tag("direction", "prompt")
                    .register(meterRegistry).increment(Math.max(0, promptTokens));
            Counter.builder("dolphin.agent.tokens").tag("direction", "completion")
                    .register(meterRegistry).increment(Math.max(0, completionTokens));
            if (cost > 0) {
                Counter.builder("dolphin.agent.cost").register(meterRegistry).increment(cost);
            }
        } catch (Exception e) {
            fail("usage");
            log.warn("[agent-trace] 记录 usage 失败 runId={}: {}", runId, e.getMessage());
        }
    }

    /** 结束 run;失败只告警 */
    public void finishRun(String runId, String status, String stopReason, Double confidence, long latencyMs) {
        if (!enabled() || runId == null) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx -> {
                AgentRunEntity run = runRepository.findByRunId(runId).orElse(null);
                if (run == null || !"RUNNING".equals(run.getStatus())) {
                    return;
                }
                run.setStatus(status);
                run.setStopReason(stopReason);
                run.setFinalConfidence(confidence);
                run.setLatencyMs(latencyMs);
                run.setFinishedAt(Instant.now());
                runRepository.save(run);
            });
            Counter.builder("dolphin.agent.runs")
                    .tag("status", status == null ? "unknown" : status)
                    .register(meterRegistry).increment();
        } catch (Exception e) {
            fail("finish");
            log.warn("[agent-trace] 结束轨迹失败 runId={}: {}", runId, e.getMessage());
        }
    }

    /** 按工单查询 run + step(按开始时间升序) */
    public List<RunView> runsByTicket(String ticketId) {
        List<AgentRunEntity> runs = runRepository.findByTicketIdOrderByStartedAtAsc(ticketId);
        return runs.stream().map(this::toView).toList();
    }

    /** 运营查询最近 run(可按状态过滤) */
    public List<RunView> recentRuns(String status) {
        List<AgentRunEntity> runs = status == null || status.isBlank()
                ? runRepository.findTop100ByOrderByStartedAtDesc()
                : runRepository.findTop100ByStatusOrderByStartedAtDesc(status);
        return runs.stream().map(this::toView).toList();
    }

    public Optional<RunView> findByRunId(String runId) {
        return runRepository.findByRunId(runId).map(this::toView);
    }

    private RunView toView(AgentRunEntity e) {
        List<StepView> steps = stepRepository.findByRunIdOrderByStepNoAsc(e.getRunId()).stream()
                .map(StepView::from).toList();
        return new RunView(e.getRunId(), e.getTicketId(), e.getTenantId(), e.getParentRunId(),
                e.getAgentName(), e.getMode(), e.getStatus(), e.getGoal(), e.getFinalConfidence(),
                e.getStopReason(),
                e.getStepCount(), e.getToolCallCount(), e.getPromptTokens(), e.getCompletionTokens(),
                e.getCost(), e.getLatencyMs(), e.getStartedAt(), e.getFinishedAt(), steps);
    }

    private String summarize(String value) {
        if (value == null) {
            return null;
        }
        String masked = PiiMasker.mask(value);
        int max = Math.max(64, properties.getMaxSummaryChars());
        return masked.length() <= max ? masked : masked.substring(0, max);
    }

    private static String digest(String value) {
        if (value == null) {
            return null;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private void fail(String phase) {
        Counter.builder("dolphin.agent.trace.persist.failures")
                .tag("phase", phase).register(meterRegistry).increment();
    }

    /** 轨迹 run 视图 */
    public record RunView(String runId, String ticketId, String tenantId, String parentRunId,
                          String agentName,
                          String mode, String status, String goal, Double finalConfidence,
                          String stopReason, int stepCount, int toolCallCount,
                          int promptTokens, int completionTokens, double cost, long latencyMs,
                          Instant startedAt, Instant finishedAt, List<StepView> steps) {
    }

    /** 轨迹 step 视图 */
    public record StepView(int stepNo, String phase, String toolName, String inputSummary,
                           String outputSummary, String inputDigest, String outputDigest,
                           String status, String error, long latencyMs,
                           int promptTokens, int completionTokens, double cost, Instant createdAt) {
        static StepView from(AgentStepEntity e) {
            return new StepView(e.getStepNo(), e.getPhase(), e.getToolName(), e.getInputSummary(),
                    e.getOutputSummary(), e.getInputDigest(), e.getOutputDigest(), e.getStatus(),
                    e.getError(), e.getLatencyMs(), e.getPromptTokens(), e.getCompletionTokens(),
                    e.getCost(), e.getCreatedAt());
        }
    }
}
