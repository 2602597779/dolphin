package com.dolphin.cloud;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;

/**
 * 固定 Bearer Token 签名:适用于平台网关/内部 OpenAPI 的静态令牌鉴权。
 *
 * <p>令牌只从配置(环境变量)注入;为空时由 {@link RestCloudTransport#createSigner} 在启动期
 * 显式拒绝——绝不以"无 Authorization 头"的状态访问真实云。
 */
final class BearerCloudSigner implements CloudSigner {

    private final String token;

    BearerCloudSigner(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("dolphin.cloud.auth.mode=bearer 但 token 为空:"
                    + "请通过 DOLPHIN_CLOUD_TOKEN 注入,禁止以无凭证状态访问真实云");
        }
        this.token = token;
    }

    @Override
    public void sign(HttpRequest request, byte[] body) {
        request.getHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
