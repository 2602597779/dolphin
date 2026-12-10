package com.dolphin.ticket.rag;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 检索链路指标:召回量、过滤量、零结果率与耗时。
 *
 * <p>指标名统一以 {@code dolphin.knowledge.retrieval} 开头,可直接在
 * Prometheus/Grafana 里观察检索质量变化;过滤原因按 version/tenant/acl
 * 分标签,便于定位「召回有结果但被过滤光」的问题。
 */
@Component
public class KnowledgeRetrievalMetrics {

    private final Timer vectorLatency;
    private final Timer keywordLatency;
    private final Timer totalLatency;
    private final Timer rerankLatency;
    private final DistributionSummary vectorRecalled;
    private final DistributionSummary keywordRecalled;
    private final DistributionSummary fusedRecalled;
    private final DistributionSummary rerankRecalled;
    private final Counter rerankSuccess;
    private final Counter rerankFallback;
    private final Counter rerankEmpty;
    private final Counter hitCounter;
    private final Counter missCounter;
    private final Counter filteredVersion;
    private final Counter filteredTenant;
    private final Counter filteredAcl;
    private final Counter filteredMissing;
    private final Counter feedbackAdjusted;

    public KnowledgeRetrievalMetrics(MeterRegistry registry) {
        this.vectorLatency = Timer.builder("dolphin.knowledge.retrieval.latency")
                .tag("channel", "vector").register(registry);
        this.keywordLatency = Timer.builder("dolphin.knowledge.retrieval.latency")
                .tag("channel", "keyword").register(registry);
        this.totalLatency = Timer.builder("dolphin.knowledge.retrieval.latency")
                .tag("channel", "total").register(registry);
        this.vectorRecalled = DistributionSummary.builder("dolphin.knowledge.retrieval.recalled")
                .tag("channel", "vector").register(registry);
        this.keywordRecalled = DistributionSummary.builder("dolphin.knowledge.retrieval.recalled")
                .tag("channel", "keyword").register(registry);
        this.fusedRecalled = DistributionSummary.builder("dolphin.knowledge.retrieval.recalled")
                .tag("channel", "fused").register(registry);
        this.rerankLatency = Timer.builder("dolphin.knowledge.retrieval.latency")
                .tag("channel", "rerank").register(registry);
        this.rerankRecalled = DistributionSummary.builder("dolphin.knowledge.retrieval.recalled")
                .tag("channel", "rerank").register(registry);
        this.rerankSuccess = Counter.builder("dolphin.knowledge.retrieval.rerank")
                .tag("outcome", "success").register(registry);
        this.rerankFallback = Counter.builder("dolphin.knowledge.retrieval.rerank")
                .tag("outcome", "fallback").register(registry);
        this.rerankEmpty = Counter.builder("dolphin.knowledge.retrieval.rerank")
                .tag("outcome", "empty").register(registry);
        this.hitCounter = Counter.builder("dolphin.knowledge.retrieval.requests")
                .tag("outcome", "hit").register(registry);
        this.missCounter = Counter.builder("dolphin.knowledge.retrieval.requests")
                .tag("outcome", "miss").register(registry);
        this.filteredVersion = Counter.builder("dolphin.knowledge.retrieval.filtered")
                .tag("reason", "version").register(registry);
        this.filteredTenant = Counter.builder("dolphin.knowledge.retrieval.filtered")
                .tag("reason", "tenant").register(registry);
        this.filteredAcl = Counter.builder("dolphin.knowledge.retrieval.filtered")
                .tag("reason", "acl").register(registry);
        this.filteredMissing = Counter.builder("dolphin.knowledge.retrieval.filtered")
                .tag("reason", "missing").register(registry);
        this.feedbackAdjusted = Counter.builder("dolphin.knowledge.retrieval.feedback")
                .tag("outcome", "adjusted").register(registry);
    }

    public void recordVector(int recalled, long nanos) {
        vectorLatency.record(nanos, TimeUnit.NANOSECONDS);
        vectorRecalled.record(recalled);
    }

    public void recordKeyword(int recalled, long nanos) {
        keywordLatency.record(nanos, TimeUnit.NANOSECONDS);
        keywordRecalled.record(recalled);
    }

    public void recordFused(int recalled) {
        fusedRecalled.record(recalled);
    }

    /** outcome: success=真实重排返回, fallback=降级原顺序, empty=重排后无候选 */
    public void recordRerank(int recalled, long nanos, String outcome) {
        rerankLatency.record(nanos, TimeUnit.NANOSECONDS);
        rerankRecalled.record(recalled);
        switch (outcome) {
            case "success" -> rerankSuccess.increment();
            case "empty" -> rerankEmpty.increment();
            default -> rerankFallback.increment();
        }
    }

    public void recordTotal(long nanos, boolean hit) {
        totalLatency.record(nanos, TimeUnit.NANOSECONDS);
        if (hit) {
            hitCounter.increment();
        } else {
            missCounter.increment();
        }
    }

    /** 本次检索中参与反馈加权排序的文章数 */
    public void recordFeedbackAdjusted(int articles) {
        if (articles > 0) {
            feedbackAdjusted.increment(articles);
        }
    }

    public void recordFiltered(String reason) {
        switch (reason) {
            case "version" -> filteredVersion.increment();
            case "tenant" -> filteredTenant.increment();
            case "acl" -> filteredAcl.increment();
            default -> filteredMissing.increment();
        }
    }
}
