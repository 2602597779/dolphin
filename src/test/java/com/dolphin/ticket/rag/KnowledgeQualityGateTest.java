package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeQualityGateTest {

    private final KnowledgeProperties properties = new KnowledgeProperties();
    private final KnowledgeQualityGate gate = new KnowledgeQualityGate(properties);

    @Test
    void noHitsIsInsufficient() {
        KnowledgeQualityGate.Assessment assessment = gate.assess(List.of());

        assertThat(assessment.sufficient()).isFalse();
        assertThat(assessment.confidence()).isZero();
    }

    @Test
    void highScoreIsSufficient() {
        KnowledgeQualityGate.Assessment assessment = gate.assess(List.of(hit(0.82)));

        assertThat(assessment.sufficient()).isTrue();
        assertThat(assessment.confidence()).isGreaterThanOrEqualTo(0.82);
    }

    @Test
    void lowScoreIsInsufficient() {
        KnowledgeQualityGate.Assessment assessment = gate.assess(List.of(hit(0.10)));

        assertThat(assessment.sufficient()).isFalse();
    }

    private static TicketRetriever.KnowledgeHit hit(double score) {
        return new TicketRetriever.KnowledgeHit("kb-1", 1, null, -1, "标题", "", "片段", score, 0.01);
    }
}
