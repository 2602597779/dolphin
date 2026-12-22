package com.dolphin.ticket.memory;

import com.dolphin.ticket.infra.audit.AuditLogger;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 情景记忆只读工具:命中摘要、空结果、空 query。 */
class IncidentMemoryToolsTest {

    private final IncidentMemoryService memoryService = mock(IncidentMemoryService.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final IncidentMemoryTools tools = new IncidentMemoryTools(memoryService, auditLogger);

    @Test
    void hitsAreSummarizedWithTicketAndScore() {
        when(memoryService.recallSimilar("OOM", 3)).thenReturn(List.of(
                new IncidentMemoryService.EpisodeView("e1", "T1", "i-1", "实例 OOM",
                        "堆内存不足", "调整堆内存并重启", "RESOLVED", 0.8, 0.9)));

        String result = tools.searchSimilarIncidents("OOM");

        assertThat(result).contains("相似历史故障情景")
                .contains("[T1]")
                .contains("score=0.90")
                .contains("resolution=调整堆内存并重启");
    }

    @Test
    void emptyAndBlankQueriesAreExplicit() {
        when(memoryService.recallSimilar("网络", 3)).thenReturn(List.of());

        assertThat(tools.searchSimilarIncidents("网络")).contains("无与「网络」相似");
        assertThat(tools.searchSimilarIncidents(" ")).contains("query 为空");
    }
}
