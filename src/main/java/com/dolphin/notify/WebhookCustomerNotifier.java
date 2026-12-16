package com.dolphin.notify;

import com.dolphin.customer.repo.CustomerContactEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 客户 webhook 通道:POST JSON 到联系方式地址,2xx 视为送达。
 *
 * <p>失败只记录并返回 false,由 outbox 统一退避重试;不向工单主流程抛异常。
 */
public class WebhookCustomerNotifier implements CustomerNotifier {

    private static final Logger log = LoggerFactory.getLogger(WebhookCustomerNotifier.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public WebhookCustomerNotifier(CustomerNotificationProperties properties) {
        this(defaultRestClient(properties.getTimeout()), new ObjectMapper());
    }

    WebhookCustomerNotifier(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    static RestClient defaultRestClient(java.time.Duration timeout) {
        return RestClient.builder()
                .requestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(timeout).build()))
                .build();
    }

    @Override
    public boolean send(CustomerContactEntity contact, String eventType, String subject, String content) {
        if (contact == null || contact.getAddress() == null || contact.getAddress().isBlank()) {
            return false;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", eventType);
        payload.put("subject", subject);
        payload.put("content", content);
        try {
            String body = objectMapper.writeValueAsString(payload);
            restClient.post()
                    .uri(contact.getAddress())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            log.warn("[customer-notify] webhook 发送失败 tenant={} address={}: {}",
                    contact.getTenantId(), mask(contact.getAddress()), e.getMessage());
            return false;
        }
    }

    /** 日志里不落完整 webhook 地址(可能含签名 token) */
    private static String mask(String address) {
        return address.length() <= 16 ? "***" : address.substring(0, 12) + "***";
    }
}
