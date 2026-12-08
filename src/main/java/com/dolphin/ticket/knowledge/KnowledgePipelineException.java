package com.dolphin.ticket.knowledge;

/** 知识摄取流水线异常:携带失败阶段,任务据此落 FAILED 并支持从该阶段重试。 */
public class KnowledgePipelineException extends RuntimeException {

    private final String stage;

    public KnowledgePipelineException(String stage, String message) {
        super(message);
        this.stage = stage;
    }

    public String getStage() {
        return stage;
    }
}
