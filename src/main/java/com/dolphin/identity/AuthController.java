package com.dolphin.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 运营登录入口:用户名/密码换取短期 JWT + 长期刷新令牌。
 *
 * <p>会话策略:
 * <ul>
 *   <li>access token 短命(默认 30 分钟),过期由客户端静默刷新;</li>
 *   <li>refresh token 不透明随机串,服务端只存哈希;普通登录 14 天绝对上限 + 60 分钟空闲超时;</li>
 *   <li>"记住我"放宽到 30 天且不因空闲退出;</li>
 *   <li>刷新即轮换,旧令牌立即作废(重放失败);登出撤销当前令牌。</li>
 * </ul>
 *
 * <p>安全语义:
 * <ul>
 *   <li>账号不存在、密码错误、已吊销统一 401 + 同一文案,不泄露账号状态;</li>
 *   <li>JWT 只携带身份/角色/team,不放权限明细;权限仍由服务端 {@code PermissionMatrix} 裁决;</li>
 *   <li>静态 {@code X-Operator-Key} 继续可用(demo/兼容),JWT 与它共存但优先解析。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final String ERROR = "用户名或密码错误";
    private static final String REFRESH_ERROR = "刷新令牌无效或已过期,请重新登录";

    /** rememberMe 为 null 时按 false 处理(兼容旧客户端只传用户名/密码) */
    public record LoginRequest(String username, String password, Boolean rememberMe) {
        public LoginRequest(String username, String password) {
            this(username, password, false);
        }
    }

    public record RefreshRequest(String refreshToken) {
    }

    private final AppUserService appUserService;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;

    public AuthController(AppUserService appUserService, JwtService jwtService,
                          RefreshTokenService refreshTokenService) {
        this.appUserService = appUserService;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) LoginRequest request) {
        if (request == null || request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "username/password 不能为空"));
        }
        Optional<AppUserService.AppUser> user =
                appUserService.authenticatePassword(request.username(), request.password());
        if (user.isEmpty()) {
            log.warn("[auth] 登录失败 username={}", request.username());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", ERROR));
        }
        AppUserService.AppUser authenticated = user.get();
        boolean rememberMe = Boolean.TRUE.equals(request.rememberMe());
        JwtService.Issued access = jwtService.issue(authenticated);
        RefreshTokenService.Issued refresh =
                refreshTokenService.issue(authenticated.id(), rememberMe);
        log.info("[auth] 登录成功 username={} role={} team={} rememberMe={}",
                authenticated.username(), authenticated.role(), authenticated.teamId(), rememberMe);
        return ResponseEntity.ok(sessionBody(authenticated, access, refresh));
    }

    /** 刷新:轮换 refresh token 并返回新的 access + refresh;失败统一 401 */
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh(@RequestBody(required = false) RefreshRequest request) {
        if (request == null || request.refreshToken() == null || request.refreshToken().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "refreshToken 不能为空"));
        }
        Optional<RefreshTokenService.Rotated> rotated =
                refreshTokenService.rotate(request.refreshToken());
        if (rotated.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", REFRESH_ERROR));
        }
        AppUserService.AppUser user = rotated.get().user();
        return ResponseEntity.ok(sessionBody(user, jwtService.issue(user), rotated.get().refresh()));
    }

    /** 登出:幂等撤销当前刷新令牌(access token 到期前仍有效,但无法再续期) */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(@RequestBody(required = false) RefreshRequest request) {
        refreshTokenService.revoke(request == null ? null : request.refreshToken());
        return ResponseEntity.ok(Map.of("revoked", true));
    }

    private Map<String, Object> sessionBody(AppUserService.AppUser user, JwtService.Issued access,
                                            RefreshTokenService.Issued refresh) {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("id", user.id());
        profile.put("username", user.username());
        profile.put("displayName", user.displayName());
        profile.put("role", user.role());
        profile.put("teamId", user.teamId());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", access.token());
        body.put("tokenType", "Bearer");
        body.put("expiresIn", jwtService.ttlSeconds());
        body.put("expiresAt", access.expiresAt().toString());
        body.put("refreshToken", refresh.token());
        body.put("refreshExpiresAt", refresh.expiresAt().toString());
        body.put("user", profile);
        return body;
    }
}
