package com.dolphin.ticket.observability;

import com.dolphin.ticket.observability.repo.AgentRunEntity;
import com.dolphin.ticket.observability.repo.AgentRunRepository;
import com.dolphin.ticket.observability.repo.AgentStepRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Agent 轨迹持久化:run/step、PII 脱敏、usage 归因、完成幂等、开关关闭。
 *
 * <p>关闭测试事务包裹,让 recorder 的 REQUIRES_NEW 行级事务真实提交。
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AgentTraceRecorderTest {

    @Autowired
    private AgentRunRepository runRepository;
    @Autowired
    private AgentStepRepository stepRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private AgentTraceProperties properties;
    private AgentTraceRecorder recorder;

    @BeforeEach
    void setUp() {
        stepRepository.deleteAll();
        runRepository.deleteAll();
        properties = new AgentTraceProperties();
        recorder = new AgentTraceRecorder(runRepository, stepRepository, properties,
                new SimpleMeterRegistry(), transactionManager);
    }

    @Test
    void recordsRunStepsUsageAndFinish() {
        String runId = recorder.startRun("diagnosis", "T1", "cust-001",
                "定位故障", "LEGACY");
        assertThat(runId).isNotBlank();

        recorder.appendStep(runId, 1, "PLAN", null,
                "联系邮箱 zhangsan@example.com", "先查实例状态", "OK", null, 3);
        recorder.appendStep(runId, 2, "TOOL", "getInstanceStatus",
                "{\"instanceId\":\"i-abc123\"}", "RUNNING", "OK", null, 12);
        recorder.recordUsage(runId, 120, 30, 0.002);
        recorder.finishRun(runId, "SUCCESS", "completed", 0.9, 88);

        AgentTraceRecorder.RunView view = recorder.findByRunId(runId).orElseThrow();
        assertThat(view.status()).isEqualTo("SUCCESS");
        assertThat(view.stopReason()).isEqualTo("completed");
        assertThat(view.finalConfidence()).isEqualTo(0.9);
        assertThat(view.stepCount()).isEqualTo(2);
        assertThat(view.toolCallCount()).isEqualTo(1);
        assertThat(view.promptTokens()).isEqualTo(120);
        assertThat(view.completionTokens()).isEqualTo(30);
        assertThat(view.cost()).isEqualTo(0.002);
        assertThat(view.latencyMs()).isEqualTo(88);
        assertThat(view.finishedAt()).isNotNull();
        assertThat(view.steps()).hasSize(2);
        // 摘要脱敏:邮箱不能原样落库
        assertThat(view.steps().get(0).inputSummary()).contains("z***@example.com")
                .doesNotContain("zhangsan@example.com");
        // usage 归因到最近一步
        assertThat(view.steps().get(1).promptTokens()).isEqualTo(120);
        assertThat(view.steps().get(1).cost()).isEqualTo(0.002);
        assertThat(view.steps().get(1).inputDigest()).hasSize(64);
    }

    @Test
    void finishIsIdempotent() {
        String runId = recorder.startRun("diagnosis", "T2", null, "goal", "LEGACY");
        recorder.finishRun(runId, "SUCCESS", "done", null, 10);
        recorder.finishRun(runId, "FAILED", "late", null, 99);

        AgentRunEntity entity = runRepository.findByRunId(runId).orElseThrow();
        assertThat(entity.getStatus()).isEqualTo("SUCCESS");
        assertThat(entity.getStopReason()).isEqualTo("done");
    }

    @Test
    void childRunIsLinkedToParent() {
        String parent = recorder.startRun("diagnosis-multi", "T7", null, "协作", "MULTI");
        String child = recorder.startRun("diagnosis", "T7", null, "调查", "PLANNING");

        recorder.linkParent(child, parent);

        assertThat(recorder.findByRunId(child).orElseThrow().parentRunId()).isEqualTo(parent);
        assertThat(recorder.childRuns(parent)).extracting(AgentTraceRecorder.RunView::runId)
                .containsExactly(child);
    }

    @Test
    void disabledSwitchIsNoOp() {
        properties.setEnabled(false);
        assertThat(recorder.startRun("diagnosis", "T3", null, "goal", "LEGACY")).isNull();
        recorder.appendStep("none", 1, "TOOL", "x", "in", "out", "OK", null, 1);
        assertThat(runRepository.findAll()).isEmpty();
        assertThat(stepRepository.findAll()).isEmpty();
    }

    @Test
    void summaryIsTruncatedToConfiguredLimit() {
        properties.setMaxSummaryChars(64);
        String runId = recorder.startRun("diagnosis", "T4", null, "goal", "LEGACY");
        recorder.appendStep(runId, 1, "OBSERVE", null, "x".repeat(500), "ok", "OK", null, 1);

        String summary = stepRepository.findByRunIdOrderByStepNoAsc(runId).get(0).getInputSummary();
        assertThat(summary).hasSize(64);
    }

    @Test
    void queryHelpersFilterByTicketAndStatus() {
        String a = recorder.startRun("diagnosis", "T5", null, "a", "LEGACY");
        String b = recorder.startRun("quality", "T6", null, "b", "LEGACY");
        recorder.finishRun(a, "SUCCESS", "done", null, 1);
        recorder.finishRun(b, "FAILED", "model-error", null, 1);

        assertThat(recorder.runsByTicket("T5")).hasSize(1);
        assertThat(recorder.recentRuns("FAILED"))
                .extracting(AgentTraceRecorder.RunView::runId).containsExactly(b);
        assertThat(recorder.findByRunId("missing")).isEqualTo(Optional.empty());
    }
}
