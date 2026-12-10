package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

    @Test
    void routesToTenantOrGlobalQueryByScope() {
        KbChunkRepository repository = mock(KbChunkRepository.class);
        when(repository.searchByTermForTenant(anyString(), eq("cust-001"), any(Pageable.class)))
                .thenReturn(List.of());
        when(repository.searchByTermGlobal(anyString(), any(Pageable.class)))
                .thenReturn(List.of());
        KeywordKnowledgeSearcher searcher =
                new KeywordKnowledgeSearcher(repository, new KnowledgeProperties());

        searcher.search("ECS", "cust-001", false);
        verify(repository).searchByTermForTenant(anyString(), eq("cust-001"), any(Pageable.class));
        verify(repository, never()).searchByTerm(anyString(), any(Pageable.class));

        searcher.search("ECS", null, true);
        verify(repository).searchByTermGlobal(anyString(), any(Pageable.class));
        verify(repository, never()).searchByTerm(anyString(), any(Pageable.class));
    }
}
