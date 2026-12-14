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
 * 运营登录入口:用户名/密码换取 JWT。
 *
 * <p>安全语义:
 * <ul>
 *   <li>账号不存在、密码错误、已吊销统一 401 + 同一文案,不泄露账号状态;</li>
 *   <li>JWT 只携带身份/角色/team,不放权限明细;权限仍由服务端 `PermissionMatrix` 裁决;</li>
 *   <li>静态 `X-Operator-Key` 继续可用(demo/兼容),JWT 与它共存但优先解析。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final String ERROR = "用户名或密码错误";

    public record LoginRequest(String username, String password) {
    }

    private final AppUserService appUserService;
    private final JwtService jwtService;

    public AuthController(AppUserService appUserService, JwtService jwtService) {
        this.appUserService = appUserService;
        this.jwtService = jwtService;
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
        JwtService.Issued issued = jwtService.issue(authenticated);
        log.info("[auth] 登录成功 username={} role={} team={}",
                authenticated.username(), authenticated.role(), authenticated.teamId());

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("id", authenticated.id());
        profile.put("username", authenticated.username());
        profile.put("displayName", authenticated.displayName());
        profile.put("role", authenticated.role());
        profile.put("teamId", authenticated.teamId());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", issued.token());
        body.put("tokenType", "Bearer");
        body.put("expiresIn", jwtService.ttlSeconds());
        body.put("expiresAt", issued.expiresAt().toString());
        body.put("user", profile);
        return ResponseEntity.ok(body);
    }
}
