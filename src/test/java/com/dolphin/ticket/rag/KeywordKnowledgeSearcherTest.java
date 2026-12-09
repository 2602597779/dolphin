package com.dolphin.ticket.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KeywordKnowledgeSearcherTest {

    @Test
    void tokenizesAsciiWordsAndChineseBigrams() {
        List<String> terms = KeywordKnowledgeSearcher.tokenize("ECS 实例怎么重置密码", 20);

        assertThat(terms).contains("ecs", "实例", "重置", "密码");
    }

    @Test
    void truncatesToMaxTerms() {
        List<String> terms = KeywordKnowledgeSearcher.tokenize("对象存储跨地域访问带宽与传输加速", 3);

        assertThat(terms).hasSize(3);
    }

    @Test
    void blankQueryProducesNoTerms() {
        assertThat(KeywordKnowledgeSearcher.tokenize("  ", 10)).isEmpty();
        assertThat(KeywordKnowledgeSearcher.tokenize(null, 10)).isEmpty();
    }
}
