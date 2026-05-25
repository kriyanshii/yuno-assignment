package com.yuno.payment.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({OrchestrationProperties.class, IdempotencyProperties.class})
public class ApplicationConfig {
}
