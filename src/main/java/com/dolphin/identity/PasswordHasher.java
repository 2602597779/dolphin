package com.dolphin.identity;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 登录密码哈希:PBKDF2-HMAC-SHA256 + 随机盐(JDK 自带,零第三方依赖)。
 *
 * <p>存储格式:{@code pbkdf2$<iterations>$<saltBase64>$<hashBase64>},参数随哈希一起保存,
 * 未来调高迭代次数不会让旧密码失效。
 *
 * <p>兼容旧数据:{@link #matches} 同时接受历史 SHA-256(运营 API-Key 哈希)格式,
 * 登录成功后由 {@link AppUserService} 透明升级为 PBKDF2——不要求一次性数据迁移。
 *
 * <p>比较一律使用 {@link MessageDigest#isEqual} 常量时间,避免逐字节短路泄露时序。
 */
public final class PasswordHasher {

    private static final String PREFIX = "pbkdf2";
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int ITERATIONS = 120_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {
    }

    /** 生成 PBKDF2 哈希(每次随机盐) */
    public static String hash(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("密码不能为空");
        }
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] hash = pbkdf2(rawPassword, salt, ITERATIONS);
        return PREFIX + "$" + ITERATIONS + "$"
                + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(hash);
    }

    /** 校验密码:支持 PBKDF2 与历史 SHA-256(64 位十六进制)两种格式 */
    public static boolean matches(String rawPassword, String stored) {
        if (rawPassword == null || stored == null || stored.isBlank()) {
            return false;
        }
        if (!stored.startsWith(PREFIX + "$")) {
            return matchesLegacySha256(rawPassword, stored);
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4) {
            return false;
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = pbkdf2(rawPassword, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 是否为 PBKDF2 格式(用于登录成功后判断是否需要升级) */
    public static boolean isModern(String stored) {
        return stored != null && stored.startsWith(PREFIX + "$");
    }

    private static boolean matchesLegacySha256(String rawPassword, String stored) {
        String actual = sha256Hex(rawPassword);
        return MessageDigest.isEqual(actual.getBytes(StandardCharsets.UTF_8),
                stored.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] pbkdf2(String rawPassword, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(rawPassword.toCharArray(), salt, iterations, HASH_BITS);
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 计算失败", e);
        }
    }

    private static String sha256Hex(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
