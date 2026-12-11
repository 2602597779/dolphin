package com.dolphin.ticket.rag;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/** Spring AI 过滤表达式 → Qdrant filter 的映射语义。 */
class QdrantFilterConverterTest {

    private final FilterExpressionBuilder builder = new FilterExpressionBuilder();

    @Test
    void equalityBecomesMatchInMust() {
        Filter.Expression expression = builder.eq("visibility", "GLOBAL").build();

        JsonNode filter = QdrantFilterConverter.toFilter(expression);

        assertThat(filter.path("must").isArray()).isTrue();
        assertThat(filter.path("must").path(0).path("key").asText()).isEqualTo("visibility");
        assertThat(filter.path("must").path(0).path("match").path("value").asText()).isEqualTo("GLOBAL");
    }

    @Test
    void orBecomesShouldWithNestedMust() {
        Filter.Expression expression = builder.or(
                builder.eq("visibility", "GLOBAL"),
                builder.or(
                        builder.eq("tenantId", "cust-001"),
                        builder.and(
                                builder.eq("tenantId", "GLOBAL"),
                                builder.eq("visibility", "RESTRICTED"))))
                .build();

        JsonNode filter = QdrantFilterConverter.toFilter(expression);

        assertThat(filter.path("should").isArray()).isTrue();
        assertThat(filter.path("should")).hasSize(2);
        assertThat(filter.path("should").path(0).path("key").asText()).isEqualTo("visibility");
        assertThat(filter.toString()).contains("RESTRICTED").contains("cust-001");
    }

    @Test
    void inAndNeBecomeMatchAnyAndMustNot() {
        JsonNode in = QdrantFilterConverter.toFilter(
                builder.in("tenantId", "a", "b").build());
        assertThat(in.path("must").path(0).path("match").path("any")).hasSize(2);

        JsonNode ne = QdrantFilterConverter.toFilter(builder.ne("status", "ARCHIVED").build());
        JsonNode negated = ne.path("must").path(0).path("must_not").path(0);
        assertThat(negated.path("key").asText()).isEqualTo("status");
        assertThat(negated.path("match").path("value").asText()).isEqualTo("ARCHIVED");
    }

    @Test
    void comparisonBecomesRange() {
        JsonNode gt = QdrantFilterConverter.toFilter(builder.gt("version", 2).build());

        assertThat(gt.path("must").path(0).path("range").path("gt").asInt()).isEqualTo(2);
    }
}
