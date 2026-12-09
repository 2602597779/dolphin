package com.dolphin.ticket.knowledge;

import com.dolphin.compliance.PiiMasker;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 知识原文清洗:编码/空白归一、HTML 去标签、Markdown 去装饰、PII 脱敏、密钥拦截、质量门禁。
 *
 * <p>清洗失败抛 {@link KnowledgePipelineException},由摄取任务落 FAILED 并保留原因;
 * 不做静默截断——超长/过短都明确拒绝,避免"看起来入库成功、实际内容残缺"。
 */
@Component
public class KnowledgeCleaner {

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");
    private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B-\\u200D\\u2060\\uFEFF]");
    private static final Pattern HTML_SCRIPT = Pattern.compile("(?is)<(script|style)[^>]*>.*?</\\1>");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[[^\\]]*]\\([^)]*\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)]\\([^)]*\\)");
    private static final Pattern INLINE_SPACES = Pattern.compile("[ \\t\\x0B\\f]+");
    private static final Pattern MULTI_BLANK = Pattern.compile("\\n{3,}");
    private static final List<Pattern> SECRET_PATTERNS = List.of(
            Pattern.compile("(?i)(api[_-]?key|secret|token|password)\\s*[:=]\\s*[A-Za-z0-9_\\-]{16,}"),
            Pattern.compile("sk-[A-Za-z0-9]{20,}"));

    private final KnowledgeProperties properties;

    public KnowledgeCleaner(KnowledgeProperties properties) {
        this.properties = properties;
    }

    /**
     * 清洗原文。
     *
     * @param raw      原始文本
     * @param mimeType 来源 MIME(用于判断是否按 HTML 处理)
     */
    public String clean(String raw, String mimeType) {
        if (raw == null || raw.isBlank()) {
            throw new KnowledgePipelineException("CLEANING", "文档内容为空");
        }
        if (raw.length() > properties.getMaxContentChars()) {
            throw new KnowledgePipelineException("CLEANING",
                    "文档超过最大字符数限制: " + properties.getMaxContentChars());
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        if (isHtml(mimeType, text)) {
            text = HTML_SCRIPT.matcher(text).replaceAll(" ");
            text = HTML_TAG.matcher(text).replaceAll(" ");
            text = decodeBasicEntities(text);
        }
        text = MD_IMAGE.matcher(text).replaceAll("");
        text = MD_LINK.matcher(text).replaceAll("$1");
        text = ZERO_WIDTH.matcher(text).replaceAll("");
        text = text.replace('\u00A0', ' ');
        text = CONTROL_CHARS.matcher(text).replaceAll("");
        text = INLINE_SPACES.matcher(text).replaceAll(" ");
        text = MULTI_BLANK.matcher(text).replaceAll("\n\n");
        text = text.strip();

        if (properties.isBlockSecrets()) {
            for (Pattern pattern : SECRET_PATTERNS) {
                if (pattern.matcher(text).find()) {
                    throw new KnowledgePipelineException("CLEANING",
                            "文档疑似包含密钥/Token/密码,已拒绝入库(请脱敏后重试)");
                }
            }
        }
        text = PiiMasker.mask(text);
        if (text.length() < properties.getMinContentChars()) {
            throw new KnowledgePipelineException("CLEANING",
                    "清洗后内容过短(最少 " + properties.getMinContentChars() + " 字符)");
        }
        return text;
    }

    private static boolean isHtml(String mimeType, String text) {
        if (mimeType != null && mimeType.toLowerCase().contains("html")) {
            return true;
        }
        String head = text.length() > 512 ? text.substring(0, 512) : text;
        return head.toLowerCase().contains("<html") || head.toLowerCase().contains("<body");
    }

    private static String decodeBasicEntities(String text) {
        return text.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
    }
}
