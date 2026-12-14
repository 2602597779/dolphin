package com.dolphin.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 运营登录与 JWT 配置({@code dolphin.auth.*})。 */
@Component
@ConfigurationProperties(prefix = "dolphin.auth")
public class AuthProperties {

    private final Jwt jwt = new Jwt();
    private final Refresh refresh = new Refresh();

    public Jwt getJwt() {
        return jwt;
    }

    public Refresh getRefresh() {
        return refresh;
    }

    public static class Jwt {
        /** HS256 密钥(至少 32 字节);空=启动时随机生成(重启后旧令牌全部失效,仅适合演示) */
        private String secret = "";

        /** 访问令牌有效期(短;过期后客户端用 refresh token 静默续期) */
        private Duration ttl = Duration.ofMinutes(30);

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

    /** 刷新令牌与会话策略 */
    public static class Refresh {
        /** 普通登录的绝对会话上限 */
        private Duration ttl = Duration.ofDays(14);

        /** 空闲超时:超过该时长未刷新即撤销,需要重新登录(应大于访问令牌有效期) */
        private Duration idleTimeout = Duration.ofMinutes(60);

        /** 勾选"记住我"后的绝对会话上限(期间不因空闲退出) */
        private Duration rememberMeTtl = Duration.ofDays(30);

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public Duration getIdleTimeout() {
            return idleTimeout;
        }

        public void setIdleTimeout(Duration idleTimeout) {
            this.idleTimeout = idleTimeout;
        }

        public Duration getRememberMeTtl() {
            return rememberMeTtl;
        }

        public void setRememberMeTtl(Duration rememberMeTtl) {
            this.rememberMeTtl = rememberMeTtl;
        }
    }
}
