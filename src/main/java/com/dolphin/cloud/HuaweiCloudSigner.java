package com.dolphin.cloud;

import org.springframework.http.HttpRequest;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 华为云 AK/SK 签名(SDK-HMAC-SHA256)。
 *
 * <p>与华为云 API Explorer / 各语言 SDK 的签名字段一致:
 * <pre>
 * CanonicalRequest = Method + '\n' + CanonicalURI + '\n' + CanonicalQuery + '\n'
 *                  + CanonicalHeaders + '\n' + SignedHeaders + '\n' + Hex(SHA256(body))
 * StringToSign     = "SDK-HMAC-SHA256" + '\n' + X-Sdk-Date + '\n' + Hex(SHA256(CanonicalRequest))
 * Authorization    = "SDK-HMAC-SHA256 Access=AK, SignedHeaders=host;x-sdk-date, Signature=..."
 * </pre>
 *
 * <p>约束与边界:
 * <ul>
 *   <li>只签 {@code host;x-sdk-date},不签业务头/body 头;请求体摘要仍参与签名;</li>
 *   <li>query 按键、值排序后按 RFC 3986 编码({@code %20} 而非 {@code +}),与华为云规范一致;</li>
 *   <li>时间戳由可注入 {@link Clock} 提供(单测固定时间得到确定性签名),生产用 UTC 当前时间;</li>
 *   <li>AK/SK 为空在装配期显式失败,不在运行期静默发送未签名请求。</li>
 * </ul>
 */
final class HuaweiCloudSigner implements CloudSigner {

    static final String ALGORITHM = "SDK-HMAC-SHA256";
    static final String SIGNED_HEADERS = "host;x-sdk-date";

    private static final DateTimeFormatter SDK_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final String accessKey;
    private final String secretKey;
    private final Clock clock;

    HuaweiCloudSigner(String accessKey, String secretKey) {
        this(accessKey, secretKey, Clock.systemUTC());
    }

    HuaweiCloudSigner(String accessKey, String secretKey, Clock clock) {
        if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("dolphin.cloud.auth.mode=ak-sk 但 AK/SK 为空:"
                    + "请通过 DOLPHIN_CLOUD_AK / DOLPHIN_CLOUD_SK 注入,禁止以无凭证状态访问真实云");
        }
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.clock = clock;
    }

    @Override
    public void sign(HttpRequest request, byte[] body) {
        URI uri = request.getURI();
        String sdkDate = SDK_DATE.format(Instant.now(clock));
        String canonicalRequest = request.getMethod().name() + "\n"
                + canonicalUri(uri) + "\n"
                + canonicalQuery(uri.getRawQuery()) + "\n"
                + "host:" + host(uri) + "\n"
                + "x-sdk-date:" + sdkDate + "\n" + "\n"
                + SIGNED_HEADERS + "\n"
                + sha256Hex(body == null ? new byte[0] : body);
        String stringToSign = ALGORITHM + "\n" + sdkDate + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        request.getHeaders().set("X-Sdk-Date", sdkDate);
        request.getHeaders().set("Authorization",
                ALGORITHM + " Access=" + accessKey
                        + ", SignedHeaders=" + SIGNED_HEADERS
                        + ", Signature=" + hmacSha256Hex(secretKey, stringToSign));
    }

    /** CanonicalURI:空路径按 "/",其余沿用原始编码路径(调用方已构造合法 URI) */
    private static String canonicalUri(URI uri) {
        String path = uri.getRawPath();
        return path == null || path.isEmpty() ? "/" : path;
    }

    /** CanonicalQuery:按 key、value 排序后 RFC 3986 编码,空 query 返回空串 */
    static String canonicalQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return "";
        }
        List<String[]> pairs = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = idx < 0 ? pair : pair.substring(0, idx);
            String value = idx < 0 ? "" : pair.substring(idx + 1);
            pairs.add(new String[]{decode(key), decode(value)});
        }
        pairs.sort(Comparator.comparing((String[] p) -> p[0]).thenComparing(p -> p[1]));
        StringBuilder canonical = new StringBuilder();
        for (String[] pair : pairs) {
            if (canonical.length() > 0) {
                canonical.append('&');
            }
            canonical.append(encode(pair[0])).append('=').append(encode(pair[1]));
        }
        return canonical.toString();
    }

    /** host[:port],默认端口(80/443)省略 */
    private static String host(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = ("http".equalsIgnoreCase(uri.getScheme()) && port == 80)
                || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443);
        return port == -1 || defaultPort ? host : host + ":" + port;
    }

    private static String encode(String raw) {
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                encoded.append((char) c);
            } else {
                encoded.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return encoded.toString();
    }

    private static String decode(String raw) {
        return java.net.URLDecoder.decode(raw, StandardCharsets.UTF_8);
    }

    private static String sha256Hex(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    private static String hmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }
}
