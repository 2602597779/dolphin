package com.dolphin.event;

/**
 * 知识库生命周期通知事件(待审/发布/驳回)。
 *
 * <p>放在中立的 {@code com.dolphin.event} 模块,避免知识服务直接依赖通知通道,
 * 也避免 ticket↔notify 形成新的模块环;由通知模块的监听器决定如何发送。
 */
public record KnowledgeNotificationEvent(String title, String text) {
}
