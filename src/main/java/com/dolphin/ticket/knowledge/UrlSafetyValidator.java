package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * URL 安全校验:只允许 http/https,默认拒绝内网/回环/链路本地/云元数据地址。
 *
 * <p>这是 SSRF 的第一道闸:抓取前解析主机并检查所有 A/AAAA 记录。
 * 诚实边界:先解析再抓取之间仍存在 DNS rebinding 窗口;生产环境应把
 * 解析结果固定到连接层(或走统一出口代理),本期按演示级防护处理。
 */
@Component
public class UrlSafetyValidator {

    private final KnowledgeProperties properties;

    public UrlSafetyValidator(KnowledgeProperties properties) {
        this.properties = properties;
    }

    public URI validate(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("url 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("URL 格式非法");
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("仅支持 http/https URL");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("URL 缺少主机名");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("URL 不允许携带用户信息");
        }
        if (properties.getUrlFetch().isBlockPrivateNetworks()) {
            checkHost(uri.getHost());
        }
        return uri;
    }

    private static void checkHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.endsWith(".localhost")) {
            throw new IllegalArgumentException("URL 指向本机地址,已拒绝");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("URL 主机无法解析: " + host);
        }
        for (InetAddress address : addresses) {
            if (isBlocked(address)) {
                throw new IllegalArgumentException("URL 指向内网/保留地址,已拒绝: " + address.getHostAddress());
            }
        }
    }

    private static boolean isBlocked(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            // 0.0.0.0/8
            if (first == 0) {
                return true;
            }
            // 100.64.0.0/10(CGNAT)
            if (first == 100 && second >= 64 && second <= 127) {
                return true;
            }
            return false;
        }
        if (bytes.length == 16) {
            // IPv6 ULA fc00::/7
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
            // IPv4-mapped IPv6 ::ffff:a.b.c.d
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF) {
                byte[] ipv4 = new byte[]{bytes[12], bytes[13], bytes[14], bytes[15]};
                try {
                    return isBlocked(InetAddress.getByAddress(ipv4));
                } catch (UnknownHostException ignored) {
                    return true;
                }
            }
        }
        return false;
    }
}
