package com.yuno.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuno.payment.config.IdempotencyProperties;
import com.yuno.payment.dto.PaymentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final String KEY_PREFIX = "idempotency:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public IdempotencyService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            IdempotencyProperties idempotencyProperties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.ttl = Duration.ofHours(idempotencyProperties.ttlHours());
    }

    public Optional<PaymentResponse> findCachedResponse(String idempotencyKey) {
        String payload = redisTemplate.opsForValue().get(buildKey(idempotencyKey));
        if (payload == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(payload, PaymentResponse.class));
        } catch (JsonProcessingException exception) {
            log.warn("Failed to deserialize cached idempotency payload for key {}", idempotencyKey, exception);
            return Optional.empty();
        }
    }

    public boolean tryAcquire(String idempotencyKey) {
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(buildKey(idempotencyKey + ":lock"), "1", ttl);
        return Boolean.TRUE.equals(acquired);
    }

    public void releaseLock(String idempotencyKey) {
        redisTemplate.delete(buildKey(idempotencyKey + ":lock"));
    }

    public void cacheResponse(String idempotencyKey, PaymentResponse response) {
        try {
            redisTemplate.opsForValue().set(buildKey(idempotencyKey), objectMapper.writeValueAsString(response), ttl);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to cache idempotency response", exception);
        } finally {
            releaseLock(idempotencyKey);
        }
    }

    public Optional<UUID> findPaymentId(String idempotencyKey) {
        String paymentId = redisTemplate.opsForValue().get(buildKey(idempotencyKey + ":payment-id"));
        if (paymentId == null) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(paymentId));
    }

    public void cachePaymentId(String idempotencyKey, UUID paymentId) {
        redisTemplate.opsForValue().set(buildKey(idempotencyKey + ":payment-id"), paymentId.toString(), ttl);
    }

    private String buildKey(String suffix) {
        return KEY_PREFIX + suffix;
    }
}
