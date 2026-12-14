package com.dolphin.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 运营登录与 JWT 配置({@code dolphin.auth.*})。 */
@Component
@ConfigurationProperties(prefix = "dolphin.auth")
public class AuthProperties {

    private final Jwt jwt = new Jwt();

    public Jwt getJwt() {
        return jwt;
    }

    public static class Jwt {
        /** HS256 密钥(至少 32 字节);空=启动时随机生成(重启后旧令牌全部失效,仅适合演示) */
        private String secret = "";

        /** 令牌有效期 */
        private Duration ttl = Duration.ofHours(8);

        /** 签发者,校验时强匹配 */
        private String issuer = "dolphin";

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }
    }
}
