package com.dolphin.llm;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * 给容器里所有 {@link ChatModel} Bean 套上 {@link UsageRecordingChatModel}。
 *
 * <p>用 BeanPostProcessor 而不是再定义一个 @Primary ChatModel:后者会与自动配置/offline 的
 * 原 Bean 形成「包装器依赖自己」的歧义;后处理器只替换实例,不参与依赖选择,offline 与真实
 * 模型走同一条采集路径。
 */
@Component
public class LlmUsageBeanPostProcessor implements BeanPostProcessor {

    private final LlmUsageRecorder recorder;

    public LlmUsageBeanPostProcessor(LlmUsageRecorder recorder) {
        this.recorder = recorder;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ChatModel chatModel && !(bean instanceof UsageRecordingChatModel)) {
            return new UsageRecordingChatModel(chatModel, recorder);
        }
        return bean;
    }
}
