package com.dolphin.ticket.observability;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 工具回调装饰器:成功/异常都落到当前 Agent 轨迹。 */
class TracedToolCallbackTest {

    private final AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);

    @Test
    void callRecordsToolStep() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-t");
        ToolCallback delegate = fakeCallback("getInstanceStatus", input -> "RUNNING");

        try (AgentRunContext ignored = AgentRunContext.start(recorder, "diagnosis", "T", null,
                "goal", "LEGACY")) {
            assertThat(new TracedToolCallback(delegate).call("{\"instanceId\":\"i-1\"}"))
                    .isEqualTo("RUNNING");
        }

        verify(recorder).appendStep(eq("run-t"), eq(1), eq("TOOL"), eq("getInstanceStatus"),
                eq("{\"instanceId\":\"i-1\"}"), eq("RUNNING"), eq("OK"), isNull(), anyLong());
    }

    @Test
    void callErrorRecordsErrorStepAndRethrows() {
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-e");
        ToolCallback delegate = fakeCallback("getMetrics", input -> {
            throw new IllegalStateException("boom");
        });

        try (AgentRunContext ignored = AgentRunContext.start(recorder, "diagnosis", "T", null,
                "goal", "LEGACY")) {
            assertThatThrownBy(() -> new TracedToolCallback(delegate).call("{}"))
                    .isInstanceOf(IllegalStateException.class);
        }

        verify(recorder).appendStep(eq("run-e"), eq(1), eq("TOOL"), eq("getMetrics"),
                eq("{}"), isNull(), eq("ERROR"), anyString(), anyLong());
    }

    private ToolCallback fakeCallback(String name, java.util.function.Function<String, String> body) {
        ToolDefinition definition = ToolDefinition.builder()
                .name(name).description("test").inputSchema("{}").build();
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                return body.apply(toolInput);
            }
        };
    }
}
