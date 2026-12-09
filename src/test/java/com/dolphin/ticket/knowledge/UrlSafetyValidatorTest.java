package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SSRF 防护回归:仅 http/https,默认拒绝回环/私网/链路本地/CGNAT/云元数据地址。 */
class UrlSafetyValidatorTest {

    private final UrlSafetyValidator validator = new UrlSafetyValidator(new KnowledgeProperties());

    @Test
    void allowsPublicHttpUrl() {
        assertThat(validator.validate("https://example.com/doc").getHost()).isEqualTo("example.com");
        assertThat(validator.validate("http://8.8.8.8/a").getHost()).isEqualTo("8.8.8.8");
    }

    @Test
    void rejectsNonHttpScheme() {
        assertThatThrownBy(() -> validator.validate("ftp://example.com/file"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("仅支持 http/https");
        assertThatThrownBy(() -> validator.validate("file:///etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("仅支持 http/https");
    }

    @Test
    void rejectsLocalhostAndLoopback() {
        assertThatThrownBy(() -> validator.validate("http://localhost:8080/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("本机");
        assertThatThrownBy(() -> validator.validate("http://127.0.0.1/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内网/保留地址");
    }

    @Test
    void rejectsPrivateAndMetadataAddresses() {
        assertThatThrownBy(() -> validator.validate("http://10.0.0.1/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内网/保留地址");
        assertThatThrownBy(() -> validator.validate("http://192.168.1.1/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内网/保留地址");
        assertThatThrownBy(() -> validator.validate("http://169.254.169.254/latest/meta-data"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内网/保留地址");
        assertThatThrownBy(() -> validator.validate("http://100.64.0.1/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内网/保留地址");
    }

    @Test
    void rejectsUserInfoAndMissingHost() {
        assertThatThrownBy(() -> validator.validate("http://user:pass@example.com/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("用户信息");
        assertThatThrownBy(() -> validator.validate("http:///a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("主机名");
    }

    @Test
    void privateNetworkCheckCanBeDisabled() {
        KnowledgeProperties properties = new KnowledgeProperties();
        properties.getUrlFetch().setBlockPrivateNetworks(false);
        UrlSafetyValidator permissive = new UrlSafetyValidator(properties);

        assertThat(permissive.validate("http://127.0.0.1:8080/a").getHost()).isEqualTo("127.0.0.1");
    }
}
