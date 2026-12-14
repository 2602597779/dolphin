package com.dolphin.llm;

/**
 * LLM 调用的线程级上下文:让底层的 ChatModel 装饰器知道「这次调用属于哪个动作」。
 *
 * <p>{@link LlmGuard} 在调用前后 set/restore;装饰器读取 action 作为指标 tag。
 * 只在线程内生效,不跨线程传递——每次模型调用都发生在发起调用的同一线程。
 */
public final class LlmUsageContext {

    private static final ThreadLocal<String> ACTION = new ThreadLocal<>();

    private LlmUsageContext() {
    }

    /** 设置当前动作,返回旧值供恢复(支持嵌套调用) */
    public static String set(String action) {
        String previous = ACTION.get();
        ACTION.set(action);
        return previous;
    }

    /** 恢复上一个动作;null 表示清除 */
    public static void restore(String previous) {
        if (previous == null) {
            ACTION.remove();
        } else {
            ACTION.set(previous);
        }
    }

    /** 当前动作;未设置时返回 "unknown" */
    public static String currentAction() {
        String action = ACTION.get();
        return action == null || action.isBlank() ? "unknown" : action;
    }
}
