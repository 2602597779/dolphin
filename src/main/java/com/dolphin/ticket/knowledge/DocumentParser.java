package com.dolphin.ticket.knowledge;

import java.util.Locale;

/**
 * 文档解析器:把上传字节转成纯文本,后续统一走清洗/分块。
 *
 * <p>格式差异只存在于解析层;清洗、去重、分块、审核、索引对格式无感知。
 */
public interface DocumentParser {

    /** 解析结果:正文 + 可选标题(HTML 的 title/h1 可自动作为文章标题) */
    record Content(String text, String title) {
    }

    /** 是否能处理该文件(按扩展名优先,MIME 兜底) */
    boolean supports(String filename, String mimeType);

    /** 解析为纯文本;失败抛 {@link KnowledgePipelineException}(stage=PARSING) */
    Content parse(byte[] bytes, String filename);

    /** 解析格式标识(UTF-8/GB18030/PDF/DOCX/HTML),用于日志与排障 */
    String format();

    /** 扩展名匹配(大小写不敏感) */
    static boolean hasExtension(String filename, String... extensions) {
        if (filename == null) {
            return false;
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        for (String extension : extensions) {
            if (lower.endsWith("." + extension)) {
                return true;
            }
        }
        return false;
    }
}
