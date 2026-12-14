package com.dolphin.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * 无第三方依赖的 HS256 JWT:签发与校验运营登录令牌。
 *
 * <p>安全约束:
 * <ul>
 *   <li>只接受 {@code alg=HS256},拒绝 {@code none}/算法混淆;</li>
 *   <li>签名比较使用 {@link MessageDigest#isEqual} 常量时间;</li>
 *   <li>校验 iss、exp(允许 0 秒时钟偏移);任何解析失败一律 empty,不抛异常给调用方;</li>
 *   <li>密钥至少 32 字节;未配置时随机生成并 WARN——重启后旧令牌失效,生产必须注入
 *       {@code DOLPHIN_AUTH_JWT_SECRET}。</li>
 * </ul>
 */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String ALG = "HS256";
    private static final String TYPE_JWT = "JWT";
    private static final String HMAC = "HmacSHA256";

    /** 解析后的令牌声明 */
    public record Claims(String userId, String username, String displayName,
                         Role role, String teamId, Instant issuedAt, Instant expiresAt) {
    }

    /** 签发结果(token + 过期时刻,供客户端刷新/展示) */
    public record Issued(String token, Instant expiresAt) {
    }

    private final ObjectMapper objectMapper;
    private final byte[] secret;
    private final String issuer;
    private final Clock clock;
    private final java.time.Duration ttl;

    @org.springframework.beans.factory.annotation.Autowired
    public JwtService(AuthProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, Clock.systemUTC());
    }

    JwtService(AuthProperties properties, ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = objectMapper;
        this.issuer = properties.getJwt().getIssuer();
        this.clock = clock;
        this.ttl = properties.getJwt().getTtl();
        this.secret = resolveSecret(properties.getJwt().getSecret());
    }

    /** 为登录成功的运营人员签发令牌 */
    public Issued issue(AppUserService.AppUser user) {
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(ttl);
        try {
            String header = encodeJson(objectMapper.createObjectNode()
                    .put("alg", ALG).put("typ", TYPE_JWT));
            ObjectNode payload = objectMapper.createObjectNode()
                    .put("iss", issuer)
                    .put("sub", user.id())
                    .put("username", user.username())
                    .put("name", user.displayName())
                    .put("role", user.role().name())
                    .put("iat", now.getEpochSecond())
                    .put("exp", expiresAt.getEpochSecond());
            if (user.teamId() != null) {
                payload.put("team", user.teamId());
            }
            String body = encodeJson(payload);
            String signature = sign(header + "." + body);
            return new Issued(header + "." + body + "." + signature, expiresAt);
        } catch (Exception e) {
            throw new IllegalStateException("签发 JWT 失败", e);
        }
    }

    /** 校验并解析令牌;失败一律 empty(调用方统一 401) */
    public Optional<Claims> parse(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            JsonNode header = objectMapper.readTree(decode(parts[0]));
            if (!ALG.equals(header.path("alg").asText())) {
                return Optional.empty();
            }
            String expected = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            JsonNode payload = objectMapper.readTree(decode(parts[1]));
            if (!issuer.equals(payload.path("iss").asText())) {
                return Optional.empty();
            }
            Instant expiresAt = Instant.ofEpochSecond(payload.path("exp").asLong());
            if (!expiresAt.isAfter(Instant.now(clock))) {
                return Optional.empty();
            }
            Role role = Role.valueOf(payload.path("role").asText());
            String team = payload.hasNonNull("team") ? payload.get("team").asText() : null;
            return Optional.of(new Claims(
                    payload.path("sub").asText(),
                    payload.path("username").asText(),
                    payload.path("name").asText(),
                    role,
                    team,
                    Instant.ofEpochSecond(payload.path("iat").asLong()),
                    expiresAt));
        } catch (RuntimeException | java.io.IOException e) {
            return Optional.empty();
        }
    }

    /** 令牌有效期(秒),供登录响应展示 */
    public long ttlSeconds() {
        return ttl.getSeconds();
    }

    private static byte[] resolveSecret(String configured) {
        if (configured == null || configured.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            log.warn("[auth] 未配置 dolphin.auth.jwt.secret,已生成临时密钥:"
                    + "重启后所有登录令牌失效;生产必须注入 DOLPHIN_AUTH_JWT_SECRET(>=32 字节)");
            return random;
        }
        byte[] bytes = configured.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("dolphin.auth.jwt.secret 长度不足 32 字节:"
                    + "HS256 密钥过短可被暴力破解,拒绝启动");
        }
        return bytes;
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret, HMAC));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("JWT 签名失败", e);
        }
    }

    private String encodeJson(JsonNode node) throws Exception {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(objectMapper.writeValueAsBytes(node));
    }

    private byte[] decode(String part) {
        return Base64.getUrlDecoder().decode(part);
    }
}
