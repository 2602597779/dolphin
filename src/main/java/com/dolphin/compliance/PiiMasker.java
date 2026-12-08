package com.dolphin.compliance;

import java.util.regex.Pattern;

/**
 * 出站文本 PII 脱敏:审计日志与通知(钉钉/告警)在落库/外发前统一掩码。
 *
 * <p>覆盖三类最常见个人信息:
 * <ul>
 *   <li>邮箱:保留首字符与域名;{@code zhangsan@example.com → z***@example.com}</li>
 *   <li>中国大陆手机号:{@code 13812345678 → 138****5678}</li>
 *   <li>18 位身份证号:{@code 110101199001011234 → 110101********1234}</li>
 * </ul>
 *
 * <p>边界:工单原文仍按原样落库(客服处理需要完整信息),脱敏只作用于
 * "会被长期留存/跨系统外发"的审计与通知文本;这不是数据库加密方案。
 */
public final class PiiMasker {

    private static final Pattern EMAIL =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private static final Pattern MOBILE =
            Pattern.compile("\\b(1[3-9]\\d)\\d{4}(\\d{4})\\b");

    private static final Pattern ID_CARD =
            Pattern.compile("\\b(\\d{6})\\d{8}(\\d{3}[0-9Xx])\\b");

    private PiiMasker() {
    }

    /** 对文本做 PII 掩码;null 原样返回 */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String masked = EMAIL.matcher(text).replaceAll("$1***$2");
        masked = ID_CARD.matcher(masked).replaceAll("$1********$2");
        return MOBILE.matcher(masked).replaceAll("$1****$2");
    }
}
