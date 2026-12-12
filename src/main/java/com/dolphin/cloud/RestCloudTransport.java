package com.dolphin.cloud;

import com.dolphin.ticket.service.HttpTransport;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * {@link HttpTransport} 的 Spring RestClient 实现:集中处理建连/读超时、鉴权签名、熔断、
 * 指标与重试策略,使 {@code HttpCloudApi} 保持纯映射。
 *
 * <p>重试策略(按 HTTP method 区分,配置见 {@code dolphin.cloud.retry.read-max-attempts}):
 * <ul>
 *   <li><b>GET(读)可有限重试</b>:覆盖两类瞬时故障——连接失败/读超时({@link ResourceAccessException})
 *       与 5xx 服务端错误;404 与其他 4xx 不重试(资源不存在/请求本身有错,重试无意义,
 *       "未生效→已生效"的等待由上层轮询节奏决定,不归 transport);</li>
 *   <li><b>POST(写)绝不重试,单次发出</b>:失败立即显式抛异常,是否重提由人工/审批决策
 *       (clientToken 幂等由受理方保证,提交方盲目重试会造成重复重启/重复退款)。</li>
 * </ul>
 *
 * <p>鉴权:{@code none}(mock 网关) / {@code bearer}(固定 token) / {@code ak-sk}(华为云
 * SDK-HMAC-SHA256)。签名由 {@link CloudSigner} 在请求拦截器里逐请求附加;凭证缺失在装配期
 * 显式失败,绝不以无凭证状态访问真实云。
 *
 * <p>熔断与指标:连续失败(连接失败/超时/5xx)达阈值后快速失败,半开探测恢复;每次 exchange
 * 记录 {@code dolphin.cloud.requests{method,outcome}} 与 {@code dolphin.cloud.request.duration{method}}。
 */
public class RestCloudTransport implements HttpTransport {

    private static final Logger log = LoggerFactory.getLogger(RestCloudTransport.class);
    private static final String METRIC_REQUESTS = "dolphin.cloud.requests";
    private static final String METRIC_DURATION = "dolphin.cloud.request.duration";

    private final RestClient restClient;
    private final String baseUrl;
    private final int readMaxAttempts;
    private final CloudCircuitBreaker circuitBreaker;
    private final MeterRegistry meterRegistry;

    /** 生产构造器:超时/鉴权/重试/熔断参数全部来自 {@code dolphin.cloud.*} 配置 */
    public RestCloudTransport(CloudApiProperties properties, MeterRegistry meterRegistry) {
        this(buildRestClient(properties), properties.getBaseUrl(), properties.getRetry().getReadMaxAttempts(),
                CloudCircuitBreaker.of(properties.getCircuitBreaker().isEnabled(),
                        properties.getCircuitBreaker().getFailureThreshold(),
                        properties.getCircuitBreaker().getOpenDuration(),
                        java.time.Clock.systemUTC()),
                meterRegistry);
    }

    /** 测试/定制构造器:注入外部构建的 RestClient(如 MockRestServiceServer 绑定),关闭熔断与指标 */
    RestCloudTransport(RestClient restClient, String baseUrl, int readMaxAttempts) {
        this(restClient, baseUrl, readMaxAttempts, CloudCircuitBreaker.disabled(), null);
    }

    RestCloudTransport(RestClient restClient, String baseUrl, int readMaxAttempts,
                       CloudCircuitBreaker circuitBreaker, MeterRegistry meterRegistry) {
        this.restClient = restClient;
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.readMaxAttempts = Math.max(1, readMaxAttempts);
        this.circuitBreaker = circuitBreaker;
        this.meterRegistry = meterRegistry;
    }

    /** 组装生产 RestClient:JDK HttpClient 承载连接/读超时,签名拦截器逐请求附加鉴权头 */
    static RestClient buildRestClient(CloudApiProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());
        RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory);
        applySigner(builder, createSigner(properties.getAuth()));
        return builder.build();
    }

    /** 按鉴权 mode 创建签名器;非法/未实现的 mode 在装配期显式失败 */
    static CloudSigner createSigner(CloudApiProperties.Auth auth) {
        return switch (auth.getMode()) {
            case "none" -> CloudSigner.none();
            case "bearer" -> new BearerCloudSigner(auth.getToken());
            case "ak-sk" -> new HuaweiCloudSigner(auth.getAccessKey(), auth.getSecretKey());
            default -> throw new IllegalStateException(
                    "未知鉴权 mode: " + auth.getMode() + " —— 仅支持 none | bearer | ak-sk");
        };
    }

    /** 把签名器挂到 RestClient 请求拦截器:method/URI/body 在发送前才最终确定 */
    static void applySigner(RestClient.Builder builder, CloudSigner signer) {
        builder.requestInterceptor((request, body, execution) -> {
            signer.sign(request, body);
            return execution.execute(request, body);
        });
    }

    @Override
    public HttpResult exchange(HttpCall call) {
        long startNanos = System.nanoTime();
        try {
            circuitBreaker.acquire();
        } catch (CloudCircuitBreaker.CircuitOpenException e) {
            recordMetric(call.method(), "circuit_open", startNanos);
            throw e;
        }
        try {
            HttpResult result = doExchange(call);
            circuitBreaker.onResponse(result.status());
            recordMetric(call.method(), outcome(result.status()), startNanos);
            return result;
        } catch (RuntimeException e) {
            circuitBreaker.onNetworkFailure();
            recordMetric(call.method(), "network_error", startNanos);
            throw e;
        }
    }

    private HttpResult doExchange(HttpCall call) {
        boolean isRead = "GET".equals(call.method());
        int maxAttempts = isRead ? readMaxAttempts : 1;
        for (int attempt = 1; ; attempt++) {
            try {
                ResponseEntity<String> response = restClient.method(HttpMethod.valueOf(call.method()))
                        .uri(buildUri(call))
                        .retrieve()
                        .toEntity(String.class);
                return new HttpResult(response.getStatusCode().value(), response.getBody());
            } catch (RestClientResponseException e) {
                // 网关有响应:读操作仅 5xx 重试;其余(含 404)原样带回,语义判定归 HttpCloudApi
                int status = e.getStatusCode().value();
                if (isRead && status >= 500 && attempt < maxAttempts) {
                    log.warn("[cloud-transport] 读操作 5xx,准备重试({}/{}): {} {} -> HTTP {}",
                            attempt, maxAttempts, call.method(), call.path(), status);
                    continue;
                }
                return new HttpResult(status, e.getResponseBodyAsString());
            } catch (ResourceAccessException e) {
                // 无响应(连接失败/读超时):仅读操作按配置重试,写操作立即显式失败
                if (!isRead || attempt >= maxAttempts) {
                    throw new IllegalStateException("云 API 连接失败(" + call.method() + " " + call.path()
                            + ",第 " + attempt + "/" + maxAttempts + " 次尝试): " + e.getMessage()
                            + (isRead ? "" : ";写操作不自动重试,请确认受理方状态后人工决定是否重提"), e);
                }
                log.warn("[cloud-transport] 读操作连接失败,准备重试({}/{}): {} {} -> {}",
                        attempt, maxAttempts, call.method(), call.path(), e.getMessage());
            }
        }
    }

    private static String outcome(int status) {
        if (status >= 500) {
            return "server_error";
        }
        return status >= 400 ? "client_error" : "success";
    }

    private void recordMetric(String method, String outcome, long startNanos) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(METRIC_REQUESTS, "method", method, "outcome", outcome).increment();
        meterRegistry.timer(METRIC_DURATION, "method", method)
                .record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    /** 拼接完整 URL:baseUrl + 路径(已模板替换) + 查询参数(UTF-8 编码) */
    private URI buildUri(HttpCall call) {
        StringBuilder url = new StringBuilder(baseUrl).append(call.path());
        if (!call.query().isEmpty()) {
            url.append('?');
            StringBuilder query = new StringBuilder();
            call.query().forEach((key, value) -> query.append(encode(key)).append('=').append(encode(value)).append('&'));
            url.append(query, 0, query.length() - 1);
        }
        return URI.create(url.toString());
    }

    private String encode(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8);
    }

    private static String trimTrailingSlash(String baseUrl) {
        return baseUrl != null && baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
    }
}
