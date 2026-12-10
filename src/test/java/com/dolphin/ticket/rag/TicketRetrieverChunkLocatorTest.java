package com.dolphin.ticket.rag;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** chunk 级定位回归:chunkId 解析与上下文/引用中的片段序号。 */
class TicketRetrieverChunkLocatorTest {

    @Test
    void parsesChunkIndexFromChunkId() {
        assertThat(TicketRetriever.chunkIndexOf("kb:kb-ecs:v1:3")).isEqualTo(3);
        assertThat(TicketRetriever.chunkIndexOf("kb:kb-ecs:v1:not-a-number")).isEqualTo(-1);
        assertThat(TicketRetriever.chunkIndexOf("chunk-without-separator")).isEqualTo(-1);
        assertThat(TicketRetriever.chunkIndexOf(null)).isEqualTo(-1);
    }

    @Test
    void vectorPrefilterScopesCustomerToGlobalAndOwnTenant() {
        String filter = String.valueOf(TicketRetriever.vectorFilter(
                Principal.customer("cust-001", "客户A"), false));

        assertThat(filter).contains("GLOBAL", "cust-001", "RESTRICTED");
    }

    @Test
    void vectorPrefilterGlobalOnlyForSystemAndNoneForOperator() {
        String systemFilter = String.valueOf(TicketRetriever.vectorFilter(Principal.system(), true));
        assertThat(systemFilter).contains("GLOBAL");

        assertThat(TicketRetriever.vectorFilter(
                Principal.operator("u-agent", "坐席", Role.AGENT, "team-ops"), false)).isNull();
    }

    @Test
    void contextAndReferenceCarryChunkLocator() {
        TicketRetriever.KnowledgeHit hit = new TicketRetriever.KnowledgeHit(
                "kb-ecs", 1, "kb:kb-ecs:v1:2", 2, "ECS 重置密码", "密码", "片段", 0.9, 0.03);

        assertThat(TicketRetriever.format(1, hit))
                .contains("·片段2")
                .contains("ECS 重置密码");
        assertThat(CitationPostProcessor.appendReferences("答案", java.util.List.of(hit)))
                .contains("（kb-ecs#chunk-2）");
    }
}
