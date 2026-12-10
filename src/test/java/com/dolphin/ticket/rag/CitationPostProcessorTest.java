package com.dolphin.ticket.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CitationPostProcessorTest {

    private static final TicketRetriever.KnowledgeHit HIT =
            new TicketRetriever.KnowledgeHit("kb-ecs", 1, "kb:kb-ecs:v1:0", 0,
                    "ECS 重置密码", "密码", "片段", 0.9, 0.03);

    private static final TicketRetriever.KnowledgeHit HIT2 =
            new TicketRetriever.KnowledgeHit("kb-rds", 1, "kb:kb-rds:v1:1", 1,
                    "RDS 备份策略", "备份", "片段2", 0.8, 0.02);

    @Test
    void appendsReferenceSection() {
        String answer = CitationPostProcessor.appendReferences("先重启实例[1]。", List.of(HIT));

        assertThat(answer).contains("### 参考文档");
        assertThat(answer).contains("1. ECS 重置密码 / 密码（kb-ecs#chunk-0）");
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
                .isEqualTo("[2] ECS 重置密码 / 密码（片段 0）\n片段");
    }

    @Test
    void rendersCiteTagsAndOnlyListsCitedReferences() {
        String answer = CitationPostProcessor.process(
                "先重启实例<cite:doc_2>。", List.of(HIT, HIT2), true);

        assertThat(answer).contains("先重启实例<sup>[2]</sup>。");
        assertThat(answer).contains("### 参考文档");
        assertThat(answer).contains("1. RDS 备份策略 / 备份（kb-rds#chunk-1）");
        assertThat(answer).doesNotContain("ECS 重置密码");
        assertThat(answer).doesNotContain("<cite:");
    }

    @Test
    void unknownCiteTagIsRemoved() {
        String answer = CitationPostProcessor.process(
                "答案<cite:doc_9>", List.of(HIT), true);

        assertThat(answer).contains("答案");
        assertThat(answer).doesNotContain("doc_9", "<cite:");
    }

    @Test
    void truncatesIncompleteCiteTailForNonFinalFrame() {
        String partial = "答案<cite:doc_";
        assertThat(CitationPostProcessor.process(partial, List.of(HIT), false))
                .isEqualTo("答案");
        assertThat(CitationPostProcessor.truncateIncompleteCiteTail("答案< cit e:doc_1"))
                .isEqualTo("答案");
    }

    @Test
    void processWithoutCiteTagsKeepsLegacyAllReferences() {
        String answer = CitationPostProcessor.process("直接回答[1]。", List.of(HIT, HIT2), true);

        assertThat(answer).contains("### 参考文档");
        assertThat(answer).contains("ECS 重置密码").contains("RDS 备份策略");
    }
}
