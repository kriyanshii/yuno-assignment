package com.yuno.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.orchestration")
public record OrchestrationProperties(
        int maxRetries,
        long retryDelayMs,
        boolean failoverEnabled
) {
}
