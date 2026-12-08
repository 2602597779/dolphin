package com.dolphin.compliance;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** PII 脱敏回归:手机号/邮箱/身份证掩码,普通文本不受影响。 */
class PiiMaskerTest {

    @Test
    void masksMobileEmailAndIdCard() {
        String text = "联系人 13812345678,邮箱 zhangsan@example.com,身份证 110101199001011234";

        String masked = PiiMasker.mask(text);

        assertThat(masked).contains("138****5678");
        assertThat(masked).contains("z***@example.com");
        assertThat(masked).contains("110101********1234");
        assertThat(masked).doesNotContain("13812345678")
                .doesNotContain("zhangsan@example.com")
                .doesNotContain("110101199001011234");
    }

    @Test
    void leavesPlainTextAndNullUntouched() {
        assertThat(PiiMasker.mask("P1 工单已升级人工池")).isEqualTo("P1 工单已升级人工池");
        assertThat(PiiMasker.mask(null)).isNull();
        assertThat(PiiMasker.mask("")).isEmpty();
    }
}
