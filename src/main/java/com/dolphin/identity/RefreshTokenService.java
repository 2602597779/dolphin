package com.dolphin.identity;

import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import com.dolphin.identity.repo.RefreshTokenEntity;
import com.dolphin.identity.repo.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * 刷新令牌服务:不透明随机串 + 服务端哈希存储。
 *
 * <p>策略:
 * <ul>
 *   <li>普通登录:绝对上限 {@code refresh.ttl}(默认 14 天),空闲 {@code idle-timeout}(默认 60 分钟)未刷新即撤销;</li>
 *   <li>记住我:绝对上限 {@code remember-me-ttl}(默认 30 天),不因空闲退出;</li>
 *   <li>每次刷新轮换:旧令牌立即撤销,重放旧令牌失败——降低被窃令牌的可用窗口;</li>
 *   <li>刷新时重新加载用户并校验 enabled:禁用账号立即失效。</li>
 * </ul>
 */
@Service
public class RefreshTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 签发结果:明文只返回给客户端一次,库中只存哈希 */
    public record Issued(String token, Instant expiresAt) {
    }

    /** 轮换结果:新访问主体 + 新刷新令牌 */
    public record Rotated(AppUserService.AppUser user, Issued refresh) {
    }

    private final RefreshTokenRepository repository;
    private final AppUserRepository userRepository;
    private final AuthProperties properties;
    private final Clock clock;

    @Autowired
    public RefreshTokenService(RefreshTokenRepository repository,
                               AppUserRepository userRepository,
                               AuthProperties properties) {
        this(repository, userRepository, properties, Clock.systemUTC());
    }

    RefreshTokenService(RefreshTokenRepository repository,
                        AppUserRepository userRepository,
                        AuthProperties properties,
                        Clock clock) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Issued issue(String userId, boolean rememberMe) {
        Instant now = Instant.now(clock);
        Duration ttl = rememberMe
                ? properties.getRefresh().getRememberMeTtl()
                : properties.getRefresh().getTtl();
        long idleSeconds = rememberMe ? 0 : properties.getRefresh().getIdleTimeout().getSeconds();
        String raw = randomToken();
        repository.save(new RefreshTokenEntity(UUID.randomUUID().toString(), userId, hash(raw),
                now.plus(ttl), idleSeconds, now, rememberMe, now));
        return new Issued(raw, now.plus(ttl));
    }

    /** 轮换:校验存在/未撤销/未绝对过期/未空闲超时/用户仍启用,然后作废旧令牌并签发新令牌 */
    @Transactional
    public Optional<Rotated> rotate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        Optional<RefreshTokenEntity> found = repository.findByTokenHash(hash(rawToken));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshTokenEntity token = found.get();
        Instant now = Instant.now(clock);
        if (token.getRevokedAt() != null || !token.getExpiresAt().isAfter(now)) {
            return Optional.empty();
        }
        if (token.getIdleTimeoutSeconds() > 0
                && Duration.between(token.getLastUsedAt(), now).getSeconds()
                > token.getIdleTimeoutSeconds()) {
            token.setRevokedAt(now);
            repository.save(token);
            return Optional.empty();
        }
        Optional<AppUserEntity> user = userRepository.findById(token.getUserId())
                .filter(AppUserEntity::isEnabled);
        if (user.isEmpty()) {
            token.setRevokedAt(now);
            repository.save(token);
            return Optional.empty();
        }
        token.setRevokedAt(now);
        repository.save(token);
        AppUserEntity entity = user.get();
        AppUserService.AppUser principal = new AppUserService.AppUser(entity.getId(),
                entity.getUsername(), entity.getDisplayName(), entity.getRole(), entity.getTeamId());
        return Optional.of(new Rotated(principal, issue(entity.getId(), token.isRememberMe())));
    }

    /** 登出:幂等撤销指定令牌 */
    @Transactional
    public void revoke(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        repository.findByTokenHash(hash(rawToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(Instant.now(clock));
                repository.save(token);
            }
        });
    }

    /** 禁用账号/全端登出:撤销该用户全部未撤销令牌 */
    @Transactional
    public int revokeAll(String userId) {
        return repository.revokeAllByUserId(userId, Instant.now(clock));
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
