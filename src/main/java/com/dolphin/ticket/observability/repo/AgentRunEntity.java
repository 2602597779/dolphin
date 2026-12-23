package com.dolphin.ticket.observability.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Agent 一次任务的轨迹头(表 agent_run)。 */
@Entity
@Table(name = "agent_run")
public class AgentRunEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false, unique = true, length = 64)
    private String runId;

    @Column(name = "ticket_id", length = 64)
    private String ticketId;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    /** 父 run(多 Agent 协作 run);顶层 run 为 null */
    @Column(name = "parent_run_id", length = 64)
    private String parentRunId;

    @Column(name = "agent_name", nullable = false, length = 64)
    private String agentName;

    @Column(name = "mode", nullable = false, length = 32)
    private String mode;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "goal", length = 1024)
    private String goal;

    @Column(name = "final_confidence")
    private Double finalConfidence;

    @Column(name = "stop_reason", length = 64)
    private String stopReason;

    @Column(name = "step_count", nullable = false)
    private int stepCount;

    @Column(name = "tool_call_count", nullable = false)
    private int toolCallCount;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "cost", nullable = false)
    private double cost;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected AgentRunEntity() {
    }

    public AgentRunEntity(String runId, String ticketId, String tenantId, String agentName,
                          String mode, String goal, Instant startedAt) {
        this.runId = runId;
        this.ticketId = ticketId;
        this.tenantId = tenantId;
        this.agentName = agentName;
        this.mode = mode;
        this.goal = goal;
        this.status = "RUNNING";
        this.startedAt = startedAt;
    }

    public Long getId() {
        return id;
    }

    public String getRunId() {
        return runId;
    }

    public String getTicketId() {
        return ticketId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getParentRunId() {
        return parentRunId;
    }

    public void setParentRunId(String parentRunId) {
        this.parentRunId = parentRunId;
    }

    public String getAgentName() {
        return agentName;
    }

    public String getMode() {
        return mode;
    }

    public String getStatus() {
        return status;
    }

    public String getGoal() {
        return goal;
    }

    public Double getFinalConfidence() {
        return finalConfidence;
    }

    public String getStopReason() {
        return stopReason;
    }

    public int getStepCount() {
        return stepCount;
    }

    public int getToolCallCount() {
        return toolCallCount;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public double getCost() {
        return cost;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void setFinalConfidence(Double finalConfidence) {
        this.finalConfidence = finalConfidence;
    }

    public void setStopReason(String stopReason) {
        this.stopReason = stopReason;
    }

    public void setStepCount(int stepCount) {
        this.stepCount = stepCount;
    }

    public void setToolCallCount(int toolCallCount) {
        this.toolCallCount = toolCallCount;
    }

    public void setPromptTokens(int promptTokens) {
        this.promptTokens = promptTokens;
    }

    public void setCompletionTokens(int completionTokens) {
        this.completionTokens = completionTokens;
    }

    public void setCost(double cost) {
        this.cost = cost;
    }

    public void setLatencyMs(long latencyMs) {
        this.latencyMs = latencyMs;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
