package com.yuno.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.idempotency")
public record IdempotencyProperties(
        int ttlHours
) {
}
