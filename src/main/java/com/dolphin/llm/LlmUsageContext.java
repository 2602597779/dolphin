package com.dolphin.llm;

/**
 * LLM 调用的线程级上下文:让底层的 ChatModel 装饰器知道「这次调用属于哪个动作」。
 *
 * <p>{@link LlmGuard} 在调用前后 set/restore;装饰器读取 action 作为指标 tag。
 * 只在线程内生效,不跨线程传递——每次模型调用都发生在发起调用的同一线程。
 */
public final class LlmUsageContext {

    private static final ThreadLocal<String> ACTION = new ThreadLocal<>();
    private static final ThreadLocal<java.util.function.Consumer<Usage>> USAGE_LISTENER = new ThreadLocal<>();

    /** 单次模型调用的用量(成本为按价格表估算值) */
    public record Usage(int promptTokens, int completionTokens, double cost) {
    }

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

    /** 注册线程级 usage 监听(Agent 轨迹归因用),返回旧值供恢复 */
    public static java.util.function.Consumer<Usage> setUsageListener(
            java.util.function.Consumer<Usage> listener) {
        java.util.function.Consumer<Usage> previous = USAGE_LISTENER.get();
        if (listener == null) {
            USAGE_LISTENER.remove();
        } else {
            USAGE_LISTENER.set(listener);
        }
        return previous;
    }

    /** 恢复上一个 usage 监听;null 表示清除 */
    public static void restoreUsageListener(java.util.function.Consumer<Usage> previous) {
        if (previous == null) {
            USAGE_LISTENER.remove();
        } else {
            USAGE_LISTENER.set(previous);
        }
    }

    /** 通知当前线程的 usage 监听;无监听时为空操作 */
    public static void notifyUsage(int promptTokens, int completionTokens, double cost) {
        java.util.function.Consumer<Usage> listener = USAGE_LISTENER.get();
        if (listener != null) {
            listener.accept(new Usage(promptTokens, completionTokens, cost));
        }
    }
}
