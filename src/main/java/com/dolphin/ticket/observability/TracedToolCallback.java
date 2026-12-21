package com.dolphin.ticket.observability;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * Spring AI 工具回调装饰器:把工具入参/出参/耗时/异常写入当前 Agent 轨迹。
 *
 * <p>没有 {@link AgentRunContext} 时等价于原回调;轨迹记录失败也不会影响工具调用。
 */
public class TracedToolCallback implements ToolCallback {

    private final ToolCallback delegate;

    public TracedToolCallback(ToolCallback delegate) {
        this.delegate = delegate;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return AgentRunContext.traceTool(delegate.getToolDefinition().name(), toolInput,
                () -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return AgentRunContext.traceTool(delegate.getToolDefinition().name(), toolInput,
                () -> delegate.call(toolInput, toolContext));
    }
}
