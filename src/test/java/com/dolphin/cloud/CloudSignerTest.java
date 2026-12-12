package com.dolphin.cloud;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.client.MockClientHttpRequest;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 签名端口与华为云 SDK-HMAC-SHA256 规范化规则:
 * 固定时钟得到确定性签名向量、query 排序/编码、body 摘要参与签名、缺失凭证装配期失败。
 *
 * <p>期望值在测试里用独立的 canonical string + JDK MessageDigest/Hmac 重新计算,
 * 不是把被测实现再跑一遍——实现回归会直接被这个向量抓住。
 */
class CloudSignerTest {

    private static final Instant FIXED = Instant.parse("2026-12-12T00:00:00Z");
    private static final String DATE = "20261212T000000Z";
    private static final String AK = "AK";
    private static final String SK = "SK";

    @Test
    void huaweiSigner_matchesIndependentCanonicalVector() {
        HuaweiCloudSigner signer = new HuaweiCloudSigner(AK, SK,
                Clock.fixed(FIXED, ZoneOffset.UTC));
        MockClientHttpRequest request = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://mock-gateway/v1/instances/i-1?b=2&a=1"));

        signer.sign(request, new byte[0]);

        assertThat(request.getHeaders().getFirst("X-Sdk-Date")).isEqualTo(DATE);
        assertThat(request.getHeaders().getFirst("Authorization"))
                .isEqualTo("SDK-HMAC-SHA256 Access=" + AK
                        + ", SignedHeaders=host;x-sdk-date, Signature=" + expectedSignature());
    }

    @Test
    void huaweiSigner_isStableAcrossQueryOrder() {
        HuaweiCloudSigner signer = new HuaweiCloudSigner(AK, SK,
                Clock.fixed(FIXED, ZoneOffset.UTC));
        MockClientHttpRequest first = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://mock-gateway/v1/instances/i-1?a=1&b=2"));
        MockClientHttpRequest second = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://mock-gateway/v1/instances/i-1?b=2&a=1"));

        signer.sign(first, new byte[0]);
        signer.sign(second, new byte[0]);

        assertThat(first.getHeaders().getFirst("Authorization"))
                .isEqualTo(second.getHeaders().getFirst("Authorization"));
    }

    @Test
    void huaweiSigner_payloadChangesSignature() {
        HuaweiCloudSigner signer = new HuaweiCloudSigner(AK, SK,
                Clock.fixed(FIXED, ZoneOffset.UTC));
        MockClientHttpRequest empty = new MockClientHttpRequest(
                HttpMethod.POST, URI.create("http://mock-gateway/v1/orders/o-1/refund"));
        MockClientHttpRequest withBody = new MockClientHttpRequest(
                HttpMethod.POST, URI.create("http://mock-gateway/v1/orders/o-1/refund"));

        signer.sign(empty, new byte[0]);
        signer.sign(withBody, "{\"amount\":1}".getBytes(StandardCharsets.UTF_8));

        assertThat(empty.getHeaders().getFirst("Authorization"))
                .isNotEqualTo(withBody.getHeaders().getFirst("Authorization"));
    }

    @Test
    void canonicalQuery_sortsAndUsesRfc3986Encoding() {
        assertThat(HuaweiCloudSigner.canonicalQuery("b=2&a=1&a=0")).isEqualTo("a=0&a=1&b=2");
        assertThat(HuaweiCloudSigner.canonicalQuery("q=a b&x=1")).isEqualTo("q=a%20b&x=1");
        assertThat(HuaweiCloudSigner.canonicalQuery("")).isEmpty();
        assertThat(HuaweiCloudSigner.canonicalQuery(null)).isEmpty();
    }

    @Test
    void huaweiSigner_rejectsBlankCredentials() {
        assertThatThrownBy(() -> new HuaweiCloudSigner("", "SK"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AK/SK");
        assertThatThrownBy(() -> new HuaweiCloudSigner("AK", " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AK/SK");
    }

    @Test
    void noneSigner_addsNoHeaders() throws Exception {
        MockClientHttpRequest request = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://mock-gateway/v1/instances/i-1"));
        CloudSigner.none().sign(request, new byte[0]);
        assertThat(request.getHeaders().isEmpty()).isTrue();
    }

    /** 按已文档化的 canonical request 独立重算,得到固定签名向量 */
    private String expectedSignature() {
        String canonicalRequest = "GET\n"
                + "/v1/instances/i-1\n"
                + "a=1&b=2\n"
                + "host:mock-gateway\n"
                + "x-sdk-date:" + DATE + "\n"
                + "\n"
                + "host;x-sdk-date\n"
                + sha256Hex(new byte[0]);
        String stringToSign = "SDK-HMAC-SHA256\n" + DATE + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        return hmacHex(stringToSign);
    }

    private static String sha256Hex(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hmacHex(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SK.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
