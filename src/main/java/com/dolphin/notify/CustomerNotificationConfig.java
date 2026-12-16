package com.dolphin.notify;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 客户通知装配:配置绑定 + 默认 webhook 通道。 */
@Configuration
@EnableConfigurationProperties(CustomerNotificationProperties.class)
public class CustomerNotificationConfig {

    @Bean
    public CustomerNotifier customerNotifier(CustomerNotificationProperties properties) {
        return new WebhookCustomerNotifier(properties);
    }
}
