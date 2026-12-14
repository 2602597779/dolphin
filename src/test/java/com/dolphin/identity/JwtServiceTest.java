package com.dolphin.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HS256 JWT:签发/解析、篡改/过期/发行者/算法混淆拒绝、短密钥启动失败。 */
class JwtServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<Instant> now =
            new AtomicReference<>(Instant.parse("2026-12-14T00:00:00Z"));

    private JwtService service() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setSecret(SECRET);
        properties.getJwt().setTtl(Duration.ofHours(8));
        return new JwtService(properties, objectMapper, new MutableClock(now));
    }

    @Test
    void issuedTokenRoundTripsIdentityAndRole() {
        JwtService.Issued issued = service().issue(new AppUserService.AppUser(
                "u-agent", "agent", "客服坐席", Role.AGENT, "team-ops"));

        JwtService.Claims claims = service().parse(issued.token()).orElseThrow();
        assertThat(claims.userId()).isEqualTo("u-agent");
        assertThat(claims.username()).isEqualTo("agent");
        assertThat(claims.displayName()).isEqualTo("客服坐席");
        assertThat(claims.role()).isEqualTo(Role.AGENT);
        assertThat(claims.teamId()).isEqualTo("team-ops");
        assertThat(claims.expiresAt()).isEqualTo(issued.expiresAt());
    }

    @Test
    void tamperedPayloadOrSignatureIsRejected() {
        String token = service().issue(user()).token();
        String[] parts = token.split("\\.");

        String tamperedPayload = parts[0] + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"iss\":\"dolphin\",\"sub\":\"u-admin\",\"role\":\"ADMIN\",\"exp\":9999999999}"
                        .getBytes()) + "." + parts[2];
        assertThat(service().parse(tamperedPayload)).isEmpty();

        String brokenSignature = parts[0] + "." + parts[1] + "." + parts[2] + "x";
        assertThat(service().parse(brokenSignature)).isEmpty();
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService service = service();
        String token = service.issue(user()).token();
        now.set(now.get().plus(Duration.ofHours(9)));

        assertThat(service.parse(token)).isEmpty();
    }

    @Test
    void algorithmNoneIsRejected() {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes());
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"iss\":\"dolphin\",\"sub\":\"x\",\"role\":\"ADMIN\",\"exp\":9999999999}"
                        .getBytes());

        assertThat(service().parse(header + "." + payload + ".")).isEmpty();
    }

    @Test
    void wrongIssuerIsRejected() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setSecret(SECRET);
        properties.getJwt().setIssuer("another-issuer");
        JwtService other = new JwtService(properties, objectMapper, new MutableClock(now));
        String token = other.issue(user()).token();

        assertThat(service().parse(token)).isEmpty();
    }

    @Test
    void shortConfiguredSecretFailsAtStartup() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setSecret("too-short");

        assertThatThrownBy(() -> new JwtService(properties, objectMapper, new MutableClock(now)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }

    @Test
    void blankSecretGeneratesTemporaryKeyThatStillWorksInProcess() {
        AuthProperties properties = new AuthProperties();
        properties.getJwt().setSecret("");
        JwtService service = new JwtService(properties, objectMapper, new MutableClock(now));

        assertThat(service.parse(service.issue(user()).token())).isPresent();
    }

    private AppUserService.AppUser user() {
        return new AppUserService.AppUser("u-viewer", "viewer", "只读运营", Role.VIEWER, "team-ops");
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
