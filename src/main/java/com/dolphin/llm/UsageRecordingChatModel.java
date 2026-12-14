package com.dolphin.llm;

import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

/**
 * ChatModel 装饰器:对每次模型调用读取 usage 并记录 token/成本。
 *
 * <p>为什么放在最底层:各 Agent 用 {@code ChatClient.call().content()/entity()} 时会把
 * ChatResponse 元数据丢掉;在 ChatModel 层统一截获,业务代码零改动,也不会漏掉新增 Agent。
 *
 * <p>流式调用的 usage 通常只在最后一个 chunk 出现;当前工单链路全部走阻塞 call,
 * stream 仅做透传并尝试记录非空 usage(若上游每个 chunk 都带累计 usage,存在重复计数风险,
 * 接入真实流式前需按 provider 语义校准)。
 */
public class UsageRecordingChatModel implements ChatModel {

    private final ChatModel delegate;
    private final LlmUsageRecorder recorder;

    public UsageRecordingChatModel(ChatModel delegate, LlmUsageRecorder recorder) {
        this.delegate = delegate;
        this.recorder = recorder;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        ChatResponse response = delegate.call(prompt);
        record(prompt, response);
        return response;
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return delegate.stream(prompt).doOnNext(response -> record(prompt, response));
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegate.getDefaultOptions();
    }

    private void record(Prompt prompt, ChatResponse response) {
        if (response == null) {
            return;
        }
        ChatResponseMetadata metadata = response.getMetadata();
        if (metadata == null) {
            return;
        }
        Usage usage = metadata.getUsage();
        if (usage == null) {
            return;
        }
        recorder.record(resolveModel(prompt, metadata), LlmUsageContext.currentAction(),
                usage.getPromptTokens(), usage.getCompletionTokens());
    }

    private static String resolveModel(Prompt prompt, ChatResponseMetadata metadata) {
        if (metadata.getModel() != null && !metadata.getModel().isBlank()) {
            return metadata.getModel();
        }
        ChatOptions options = prompt == null ? null : prompt.getOptions();
        return options == null ? null : options.getModel();
    }
}
