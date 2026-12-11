package com.dolphin.ticket.knowledge;

/**
 * OCR 引擎 SPI:把图片字节识别为纯文本。
 *
 * <p>知识管线只依赖该接口;具体实现可以是内网多模态网关、云 OCR 或本地引擎。
 * 未配置/未启用时 {@link #available()} 返回 false,调用方必须明确拒绝而不是静默产出空文档。
 */
public interface OcrEngine {

    /** 当前环境是否具备可用的 OCR 能力(配置完整且开关打开) */
    boolean available();

    /**
     * 识别单张图片。
     *
     * @param image    图片原始字节
     * @param mimeType 图片 MIME(用于组装 data URL,如 image/png)
     * @return 识别出的纯文本;失败抛 {@link KnowledgePipelineException}(stage=PARSING)
     */
    String recognize(byte[] image, String mimeType);
}
