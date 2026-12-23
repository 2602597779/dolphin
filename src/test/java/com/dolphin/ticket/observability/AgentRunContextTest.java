package com.dolphin.ticket.observability;

import com.dolphin.llm.LlmUsageContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 轨迹上下文:工具埋点、异常记录、usage 归因、ThreadLocal 清理。 */
class AgentRunContextTest {

    private final AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);

    @Test
    void toolIsTracedAndUsageAttributed() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-1");

        try (AgentRunContext run = AgentRunContext.start(recorder, "diagnosis", "T1", "cust-001",
                "goal", "LEGACY")) {
            assertThat(AgentRunContext.current()).isSameAs(run);
            String result = AgentRunContext.traceTool("getInstanceStatus", "{\"id\":\"i-1\"}",
                    () -> "RUNNING");
            assertThat(result).isEqualTo("RUNNING");
            LlmUsageContext.notifyUsage(10, 5, 0.01);
            run.finish(AgentRunContext.STATUS_SUCCESS, "done", 0.8);
        }

        verify(recorder).appendStep(eq("run-1"), eq(1), eq("TOOL"), eq("getInstanceStatus"),
                eq("{\"id\":\"i-1\"}"), eq("RUNNING"), eq("OK"), isNull(), anyLong());
        verify(recorder).recordUsage("run-1", 10, 5, 0.01);
        verify(recorder).finishRun(eq("run-1"), eq("SUCCESS"), eq("done"), eq(0.8), anyLong());
        assertThat(AgentRunContext.current()).isNull();
    }

    @Test
    void toolErrorIsRecordedAndRethrown() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-2");

        try (AgentRunContext run = AgentRunContext.start(recorder, "diagnosis", "T2", null,
                "goal", "LEGACY")) {
            assertThatThrownBy(() -> run.tool("getMetrics", "{}", () -> {
                throw new IllegalStateException("boom");
            })).isInstanceOf(IllegalStateException.class);
            run.finish(AgentRunContext.STATUS_FAILED, "tool-error", null);
        }

        verify(recorder).appendStep(eq("run-2"), eq(1), eq("TOOL"), eq("getMetrics"),
                eq("{}"), isNull(), eq("ERROR"), anyString(), anyLong());
    }

    @Test
    void nestedRunLinksToParent() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString()))
                .thenReturn("run-parent").thenReturn("run-child");

        try (AgentRunContext parent = AgentRunContext.start(recorder, "diagnosis-multi", "T5", null,
                "goal", "MULTI")) {
            try (AgentRunContext child = AgentRunContext.start(recorder, "diagnosis", "T5", null,
                    "goal", "PLANNING")) {
                assertThat(child.runId()).isEqualTo("run-child");
            }
        }

        verify(recorder).linkParent("run-child", "run-parent");
    }

    @Test
    void noContextMeansNoTrace() {
        assertThat(AgentRunContext.traceTool("x", "in", () -> "ok")).isEqualTo("ok");
        assertThat(AgentRunContext.current()).isNull();
    }

    @Test
    void closeWithoutFinishMarksAborted() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-3");
        try (AgentRunContext ignored = AgentRunContext.start(recorder, "diagnosis", "T3", null,
                "goal", "LEGACY")) {
            // no finish
        }
        verify(recorder).finishRun(eq("run-3"), eq("ABORTED"), eq("context-closed"), isNull(), anyLong());
    }

    @Test
    void disabledRecorderStillRunsTool() {
        AgentTraceRecorder disabled = mock(AgentTraceRecorder.class);
        when(disabled.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn(null);
        try (AgentRunContext run = AgentRunContext.start(disabled, "diagnosis", "T4", null,
                "goal", "LEGACY")) {
            assertThat(run.tool("x", "in", () -> "ok")).isEqualTo("ok");
        }
        verify(disabled, org.mockito.Mockito.never()).appendStep(anyString(), anyInt(), anyString(),
                any(), any(), any(), anyString(), any(), anyLong());
    }
}
