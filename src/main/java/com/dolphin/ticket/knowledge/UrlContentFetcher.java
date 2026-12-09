package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/**
 * URL 抓取:手动处理重定向、限制体积与超时,只接受 HTML/文本内容。
 *
 * <p>重定向目标会再次经过 {@link UrlSafetyValidator},避免"公网 URL 302 到内网"
 * 绕过首轮校验。
 */
@Component
public class UrlContentFetcher {

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "text/html", "application/xhtml+xml", "text/plain", "text/markdown");

    private final KnowledgeProperties properties;
    private final UrlSafetyValidator validator;
    private final HttpClient client;

    public UrlContentFetcher(KnowledgeProperties properties, UrlSafetyValidator validator) {
        this.properties = properties;
        this.validator = validator;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.getUrlFetch().getConnectTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** 抓取结果:原始字节 + Content-Type + 最终 URL */
    public record Fetched(byte[] body, String contentType, String finalUrl) {
    }

    public Fetched fetch(String rawUrl) {
        if (!properties.getUrlFetch().isEnabled()) {
            throw new IllegalStateException("URL 抓取已停用(dolphin.knowledge.url-fetch.enabled=false)");
        }
        URI uri = validator.validate(rawUrl);
        int redirects = 0;
        while (true) {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(properties.getUrlFetch().getReadTimeoutSeconds()))
                    .header("User-Agent", properties.getUrlFetch().getUserAgent())
                    .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.1")
                    .GET()
                    .build();

            HttpResponse<InputStream> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new KnowledgePipelineException("PARSING", "URL 抓取被中断");
            } catch (Exception e) {
                throw new KnowledgePipelineException("PARSING", "URL 抓取失败: " + e.getMessage());
            }

            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location").orElse(null);
                closeQuietly(response.body());
                if (location == null || location.isBlank()) {
                    throw new KnowledgePipelineException("PARSING", "URL 重定向缺少 Location");
                }
                if (redirects >= properties.getUrlFetch().getMaxRedirects()) {
                    throw new KnowledgePipelineException("PARSING", "URL 重定向次数超过上限");
                }
                uri = validator.validate(uri.resolve(location).toString());
                redirects++;
                continue;
            }
            if (status < 200 || status >= 300) {
                closeQuietly(response.body());
                throw new KnowledgePipelineException("PARSING", "URL 返回 HTTP " + status);
            }

            String contentType = response.headers().firstValue("Content-Type").orElse("text/html");
            String mediaType = mediaType(contentType);
            if (!ALLOWED_TYPES.contains(mediaType)) {
                closeQuietly(response.body());
                throw new KnowledgePipelineException("PARSING", "URL 内容不是 HTML/文本: " + mediaType);
            }
            try (InputStream in = response.body()) {
                return new Fetched(readLimited(in), contentType, uri.toString());
            } catch (IOException e) {
                throw new KnowledgePipelineException("PARSING", "URL 内容读取失败: " + e.getMessage());
            }
        }
    }

    private byte[] readLimited(InputStream in) throws IOException {
        long max = properties.getUrlFetch().getMaxBytes();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > max) {
                throw new KnowledgePipelineException("PARSING", "URL 内容超过上限 " + max + " 字节");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static String mediaType(String contentType) {
        int index = contentType.indexOf(';');
        String value = index >= 0 ? contentType.substring(0, index) : contentType;
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // 关闭失败不影响主流程
        }
    }
}
