package com.dolphin.identity;

import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import com.dolphin.identity.repo.RefreshTokenEntity;
import com.dolphin.identity.repo.RefreshTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 刷新令牌:哈希存储、轮换、重放拒绝、绝对过期、空闲超时、记住我、禁用与撤销。 */
class RefreshTokenServiceTest {

    private static final String USER_ID = "u-agent";

    private final Map<String, RefreshTokenEntity> store = new HashMap<>();
    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private final AppUserRepository userRepository = mock(AppUserRepository.class);
    private final AtomicReference<Instant> now =
            new AtomicReference<>(Instant.parse("2026-12-14T00:00:00Z"));

    private RefreshTokenService service;
    private AppUserEntity user;

    @BeforeEach
    void setUp() {
        user = new AppUserEntity(USER_ID, "agent", "客服坐席", "api-hash", "pwd-hash",
                Role.AGENT, "team-ops", true, Instant.now());
        when(userRepository.findById(USER_ID)).thenAnswer(inv -> Optional.of(user));
        when(repository.save(any(RefreshTokenEntity.class))).thenAnswer(inv -> {
            RefreshTokenEntity entity = inv.getArgument(0);
            store.put(entity.getTokenHash(), entity);
            return entity;
        });
        when(repository.findByTokenHash(anyString())).thenAnswer(inv ->
                Optional.ofNullable(store.get(inv.<String>getArgument(0))));
        when(repository.revokeAllByUserId(anyString(), any())).thenAnswer(inv -> {
            String userId = inv.getArgument(0);
            Instant at = inv.getArgument(1);
            int count = 0;
            for (RefreshTokenEntity entity : store.values()) {
                if (userId.equals(entity.getUserId()) && entity.getRevokedAt() == null) {
                    entity.setRevokedAt(at);
                    count++;
                }
            }
            return count;
        });

        AuthProperties properties = new AuthProperties();
        properties.getRefresh().setTtl(Duration.ofDays(14));
        properties.getRefresh().setIdleTimeout(Duration.ofMinutes(60));
        properties.getRefresh().setRememberMeTtl(Duration.ofDays(30));
        service = new RefreshTokenService(repository, userRepository, properties,
                new MutableClock(now));
    }

    @Test
    void issuedTokenIsStoredHashedAndRotates() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);

        assertThat(store).hasSize(1);
        assertThat(store).doesNotContainKey(issued.token());
        assertThat(store).containsKey(RefreshTokenService.hash(issued.token()));

        RefreshTokenService.Rotated rotated = service.rotate(issued.token()).orElseThrow();
        assertThat(rotated.user().id()).isEqualTo(USER_ID);
        assertThat(rotated.refresh().token()).isNotEqualTo(issued.token());
        assertThat(service.rotate(rotated.refresh().token())).isPresent();
    }

    @Test
    void oldTokenReplayIsRejectedAfterRotation() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);
        service.rotate(issued.token()).orElseThrow();

        assertThat(service.rotate(issued.token())).isEmpty();
    }

    @Test
    void absoluteExpiryIsEnforced() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);
        now.set(now.get().plus(Duration.ofDays(15)));

        assertThat(service.rotate(issued.token())).isEmpty();
    }

    @Test
    void idleTimeoutRevokesSession() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);
        now.set(now.get().plus(Duration.ofMinutes(61)));

        assertThat(service.rotate(issued.token())).isEmpty();
    }

    @Test
    void rememberMeIgnoresIdleTimeoutWithinAbsoluteLimit() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, true);
        now.set(now.get().plus(Duration.ofHours(2)));

        assertThat(service.rotate(issued.token())).isPresent();
    }

    @Test
    void disabledUserCannotRefresh() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);
        user.setEnabled(false);

        assertThat(service.rotate(issued.token())).isEmpty();
    }

    @Test
    void logoutRevokesToken() {
        RefreshTokenService.Issued issued = service.issue(USER_ID, false);
        service.revoke(issued.token());

        assertThat(service.rotate(issued.token())).isEmpty();
        // 幂等:重复登出不抛异常
        service.revoke(issued.token());
        service.revoke(null);
    }

    @Test
    void revokeAllInvalidatesEverySessionOfUser() {
        RefreshTokenService.Issued first = service.issue(USER_ID, false);
        RefreshTokenService.Issued second = service.issue(USER_ID, true);

        assertThat(service.revokeAll(USER_ID)).isEqualTo(2);
        assertThat(service.rotate(first.token())).isEmpty();
        assertThat(service.rotate(second.token())).isEmpty();
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        private MutableClock(AtomicReference<Instant> now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
