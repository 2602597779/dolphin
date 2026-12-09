package com.dolphin.ticket.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CitationPostProcessorTest {

    private static final TicketRetriever.KnowledgeHit HIT =
            new TicketRetriever.KnowledgeHit("kb-ecs", 1, "ECS 重置密码", "密码",
                    "片段", 0.9, 0.03);

    @Test
    void appendsReferenceSection() {
        String answer = CitationPostProcessor.appendReferences("先重启实例[1]。", List.of(HIT));

        assertThat(answer).contains("### 参考文档");
        assertThat(answer).contains("1. ECS 重置密码 / 密码（kb-ecs）");
    }

    @Test
    void doesNotDuplicateExistingSection() {
        String answer = "答案\n\n### 参考文档\n1. 已有\n";

        assertThat(CitationPostProcessor.appendReferences(answer, List.of(HIT))).isEqualTo(answer);
    }

    @Test
    void emptyHitsLeaveAnswerUntouched() {
        assertThat(CitationPostProcessor.appendReferences("答案", List.of())).isEqualTo("答案");
    }

    @Test
    void promptContextIsNumbered() {
        assertThat(CitationPostProcessor.formatForPrompt(2, HIT))
                .isEqualTo("[2] ECS 重置密码 / 密码\n片段");
    }
}
