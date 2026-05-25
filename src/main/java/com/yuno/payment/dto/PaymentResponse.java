package com.yuno.payment.dto;

import com.yuno.payment.domain.Payment;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.PaymentStatus;
import com.yuno.payment.domain.ProviderId;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(
        UUID id,
        String idempotencyKey,
        BigDecimal amount,
        String currency,
        PaymentMethod paymentMethod,
        PaymentStatus status,
        ProviderId providerId,
        String providerReference,
        String failureReason,
        int attemptCount,
        boolean failoverUsed,
        Instant createdAt,
        Instant updatedAt
) {

    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getIdempotencyKey(),
                payment.getAmount(),
                payment.getCurrency(),
                payment.getPaymentMethod(),
                payment.getStatus(),
                payment.getProviderId(),
                payment.getProviderReference(),
                payment.getFailureReason(),
                payment.getAttemptCount(),
                payment.isFailoverUsed(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }
}
