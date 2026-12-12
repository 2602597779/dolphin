package com.dolphin.cloud;

import org.springframework.http.HttpRequest;

import java.io.IOException;

/**
 * 出站请求签名端口:{@code dolphin.cloud.auth.mode=none|bearer|ak-sk} 对应三种实现。
 *
 * <p>签名在 {@link org.springframework.http.client.ClientHttpRequestInterceptor} 中逐请求执行,
 * 而不是 {@code RestClient.defaultHeader} 的静态头——AK/SK 签名依赖最终的 method/URI/时间戳,
 * 提前写死必然签错。
 *
 * <p>实现方只允许<b>附加头</b>,不得改写 method/URI/body;body 由拦截器原样传入,
 * 供需要请求体摘要的签名算法使用(当前 {@code HttpCall} 无 body,但端口不假设这一点)。
 */
public interface CloudSigner {

    /** 无凭证(骨架/mock 网关) */
    static CloudSigner none() {
        return (request, body) -> {
        };
    }

    void sign(HttpRequest request, byte[] body) throws IOException;
}
