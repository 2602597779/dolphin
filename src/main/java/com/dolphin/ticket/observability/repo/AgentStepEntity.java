package com.dolphin.ticket.observability.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Agent 轨迹步骤(表 agent_step):计划/工具/观察/结论等。 */
@Entity
@Table(name = "agent_step")
public class AgentStepEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false, length = 64)
    private String runId;

    @Column(name = "step_no", nullable = false)
    private int stepNo;

    @Column(name = "phase", nullable = false, length = 32)
    private String phase;

    @Column(name = "tool_name", length = 128)
    private String toolName;

    @Column(name = "input_summary", length = 2048)
    private String inputSummary;

    @Column(name = "output_summary", length = 4096)
    private String outputSummary;

    @Column(name = "input_digest", length = 64)
    private String inputDigest;

    @Column(name = "output_digest", length = 64)
    private String outputDigest;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "error", length = 1024)
    private String error;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "cost", nullable = false)
    private double cost;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AgentStepEntity() {
    }

    public AgentStepEntity(String runId, int stepNo, String phase, String toolName,
                           String inputSummary, String outputSummary, String inputDigest,
                           String outputDigest, String status, String error, long latencyMs,
                           Instant createdAt) {
        this.runId = runId;
        this.stepNo = stepNo;
        this.phase = phase;
        this.toolName = toolName;
        this.inputSummary = inputSummary;
        this.outputSummary = outputSummary;
        this.inputDigest = inputDigest;
        this.outputDigest = outputDigest;
        this.status = status;
        this.error = error;
        this.latencyMs = latencyMs;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getRunId() {
        return runId;
    }

    public int getStepNo() {
        return stepNo;
    }

    public String getPhase() {
        return phase;
    }

    public String getToolName() {
        return toolName;
    }

    public String getInputSummary() {
        return inputSummary;
    }

    public String getOutputSummary() {
        return outputSummary;
    }

    public String getInputDigest() {
        return inputDigest;
    }

    public String getOutputDigest() {
        return outputDigest;
    }

    public String getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public long getLatencyMs() {
        return latencyMs;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void addUsage(int promptTokens, int completionTokens, double cost) {
        this.promptTokens += promptTokens;
        this.completionTokens += completionTokens;
        this.cost += cost;
    }
}
