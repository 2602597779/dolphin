package com.dolphin.identity;

import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * 运营人员鉴权:原始 key → SHA-256 → 查 app_user → 启用状态。
 *
 * <p>与客户鉴权同语义:key 不存在或人员被吊销(enabled=false)一律返回 empty,
 * 调用方统一按 401 处理,不区分"key 错误"与"已吊销"。
 */
@Service
public class AppUserService {

    /** 运营人员领域对象(对外只读,不含凭证) */
    public record AppUser(String id, String username, String displayName, Role role, String teamId) {
    }

    private final AppUserRepository repository;

    public AppUserService(AppUserRepository repository) {
        this.repository = repository;
    }

    public Optional<AppUser> authenticate(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            return Optional.empty();
        }
        return repository.findByApiKeyHash(hash(rawApiKey))
                .filter(AppUserEntity::isEnabled)
                .map(e -> new AppUser(e.getId(), e.getUsername(), e.getDisplayName(), e.getRole(), e.getTeamId()));
    }

    /**
     * 用户名/密码登录校验(PBKDF2;历史 SHA-256 兼容并透明升级)。
     *
     * <p>用户不存在、密码错误、已吊销统一返回 empty,调用方统一 401,不泄露账号是否存在。
     */
    @Transactional
    public Optional<AppUser> authenticatePassword(String username, String rawPassword) {
        if (username == null || username.isBlank() || rawPassword == null || rawPassword.isEmpty()) {
            return Optional.empty();
        }
        return repository.findByUsername(username.trim())
                .filter(AppUserEntity::isEnabled)
                .filter(e -> PasswordHasher.matches(rawPassword, storedPassword(e)))
                .map(e -> {
                    upgradeLegacyPassword(e, rawPassword);
                    return new AppUser(e.getId(), e.getUsername(), e.getDisplayName(),
                            e.getRole(), e.getTeamId());
                });
    }

    /** 优先用独立密码哈希;历史行没有该列时回退到 api_key_hash(SHA-256) */
    private static String storedPassword(AppUserEntity entity) {
        return entity.getPasswordHash() != null && !entity.getPasswordHash().isBlank()
                ? entity.getPasswordHash()
                : entity.getApiKeyHash();
    }

    /** 历史 SHA-256 登录成功后透明升级为 PBKDF2,不需要一次性数据迁移 */
    private void upgradeLegacyPassword(AppUserEntity entity, String rawPassword) {
        if (!PasswordHasher.isModern(entity.getPasswordHash())) {
            entity.setPasswordHash(PasswordHasher.hash(rawPassword));
            repository.save(entity);
        }
    }

    /** 凭证只存哈希;演示种子与测试共用同一算法 */
    public static String hash(String rawApiKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawApiKey.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
