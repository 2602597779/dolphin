# ADR-0001：零依赖 JWT / Password / Refresh Token

## 状态
已采纳

## 背景
作品集需要可离线构建（`mvn -o`），且要能讲清认证细节。引入 Spring Security + 第三方 JWT 库会带来较大依赖树，也把关键逻辑藏在框架里。

## 决策
- `JwtService` 用 JDK `Mac` 实现 HS256，显式校验 `alg`、`iss`、`exp`，拒绝 `alg=none`，常量时间比较签名。
- `PasswordHasher` 用 PBKDF2-HMAC-SHA256（`pbkdf2$iterations$salt$hash`），兼容历史 SHA-256 并透明升级。
- Refresh token 用 256-bit 随机串，服务端只存 SHA-256 摘要；轮换、空闲超时、记住我、`revokeAll` 均由服务层显式处理。
- 认证入口仍走轻量 `ApiKeyAuthFilter` + `@RequirePermission` 拦截器，不引入 Spring Security 过滤器链。

## 后果
- 优点：依赖少、逻辑可审计、面试可逐行讲。
- 代价：需自行保证加密细节正确；没有 Spring Security 生态的现成防护（CSRF、session fixation 等），当前纯 token API 影响有限。
- 未做：密钥轮换、多算法、JWKS 端点。
