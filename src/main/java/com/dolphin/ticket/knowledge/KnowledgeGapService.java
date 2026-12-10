package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbGapQueryEntity;
import com.dolphin.ticket.knowledge.repo.KbGapQueryRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识缺口分析:记录「无召回/低置信」查询,按 query 聚合出现次数与平均最高分。
 *
 * <p>写入用 REQUIRES_NEW 隔离,检索主链路即使留痕失败也不受影响;
 * 留痕失败只记日志,不抛给调用方。
 */
@Service
public class KnowledgeGapService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapService.class);

    public static final String OUTCOME_NO_RECALL = "NO_RECALL";
    public static final String OUTCOME_LOW_CONFIDENCE = "LOW_CONFIDENCE";

    private final KbGapQueryRepository gapRepository;
    private final KnowledgeProperties properties;
    private final Clock clock;
    private final Counter noRecallCounter;
    private final Counter lowConfidenceCounter;

    public KnowledgeGapService(KbGapQueryRepository gapRepository, KnowledgeProperties properties,
                               Clock clock, MeterRegistry meterRegistry) {
        this.gapRepository = gapRepository;
        this.properties = properties;
        this.clock = clock;
        this.noRecallCounter = Counter.builder("dolphin.knowledge.gap.recorded")
                .tag("outcome", OUTCOME_NO_RECALL).register(meterRegistry);
        this.lowConfidenceCounter = Counter.builder("dolphin.knowledge.gap.recorded")
                .tag("outcome", OUTCOME_LOW_CONFIDENCE).register(meterRegistry);
    }

    public record GapSummary(String query, long occurrences, double avgTopScore,
                             String lastSeen, long tenantCount) {
    }

    /** 留痕:只记录缺口;任何异常都吞掉,不影响检索 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String query, String tenantId, String outcome, int candidateCount,
                       double topScore, String reason, String source) {
        KnowledgeProperties.Gap config = properties.getGap();
        if (!config.isEnabled()) {
            return;
        }
        try {
            String text = sanitize(query, config.getMaxQueryChars());
            if (text.isEmpty()) {
                return;
            }
            gapRepository.save(new KbGapQueryEntity(text, tenantId, outcome, source,
                    candidateCount, topScore <= 0 ? null : topScore, reason, clock.instant()));
            if (OUTCOME_NO_RECALL.equals(outcome)) {
                noRecallCounter.increment();
            } else {
                lowConfidenceCounter.increment();
            }
        } catch (Exception e) {
            log.warn("[kb] 知识缺口留痕失败: {}", e.getMessage());
        }
    }

    /** 最近 N 天按 query 聚合的缺口排行 */
    public List<GapSummary> topGaps(int days, int limit) {
        int safeDays = Math.max(1, days);
        int safeLimit = Math.max(1, Math.min(200, limit));
        Instant since = clock.instant().minus(Duration.ofDays(safeDays));
        List<Object[]> rows = gapRepository.aggregateSince(since, PageRequest.of(0, safeLimit));
        List<GapSummary> summaries = new ArrayList<>();
        for (Object[] row : rows) {
            long occurrences = row[1] == null ? 0 : ((Number) row[1]).longValue();
            double avgScore = row[2] == null ? 0.0 : ((Number) row[2]).doubleValue();
            long tenantCount = row[4] == null ? 0 : ((Number) row[4]).longValue();
            summaries.add(new GapSummary((String) row[0], occurrences,
                    Math.round(avgScore * 1000.0) / 1000.0,
                    String.valueOf(row[3]), tenantCount));
        }
        return summaries;
    }

    /** 清理过期留痕,返回删除条数 */
    @Transactional
    public int cleanup() {
        int retentionDays = properties.getGap().getRetentionDays();
        if (retentionDays <= 0) {
            return 0;
        }
        Instant before = clock.instant().minus(Duration.ofDays(retentionDays));
        return gapRepository.deleteByCreatedAtBefore(before);
    }

    private static String sanitize(String query, int maxChars) {
        if (query == null) {
            return "";
        }
        String text = query.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        int limit = Math.max(1, maxChars);
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
