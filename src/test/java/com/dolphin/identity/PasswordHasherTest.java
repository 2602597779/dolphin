package com.dolphin.identity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 密码哈希:PBKDF2 往返、随机盐、历史 SHA-256 兼容与非法输入。 */
class PasswordHasherTest {

    @Test
    void pbkdf2HashMatchesOnlyTheSamePassword() {
        String hash = PasswordHasher.hash("s3cret-密码");

        assertThat(hash).startsWith("pbkdf2$");
        assertThat(PasswordHasher.matches("s3cret-密码", hash)).isTrue();
        assertThat(PasswordHasher.matches("wrong", hash)).isFalse();
        assertThat(PasswordHasher.isModern(hash)).isTrue();
    }

    @Test
    void samePasswordProducesDifferentHashesDueToRandomSalt() {
        String first = PasswordHasher.hash("same");
        String second = PasswordHasher.hash("same");

        assertThat(first).isNotEqualTo(second);
        assertThat(PasswordHasher.matches("same", first)).isTrue();
        assertThat(PasswordHasher.matches("same", second)).isTrue();
    }

    @Test
    void legacySha256HashesStillVerify() {
        String legacy = AppUserService.hash("op-demo-admin");

        assertThat(PasswordHasher.matches("op-demo-admin", legacy)).isTrue();
        assertThat(PasswordHasher.matches("wrong", legacy)).isFalse();
        assertThat(PasswordHasher.isModern(legacy)).isFalse();
    }

    @Test
    void malformedOrBlankStoredHashNeverMatches() {
        assertThat(PasswordHasher.matches("x", null)).isFalse();
        assertThat(PasswordHasher.matches("x", "")).isFalse();
        assertThat(PasswordHasher.matches("x", "pbkdf2$bad")).isFalse();
        assertThat(PasswordHasher.matches("x", "pbkdf2$abc$notbase64$notbase64")).isFalse();
    }

    @Test
    void blankPasswordCannotBeHashed() {
        assertThatThrownBy(() -> PasswordHasher.hash(""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
