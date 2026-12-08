package com.dolphin.identity;

import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import org.springframework.stereotype.Service;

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
