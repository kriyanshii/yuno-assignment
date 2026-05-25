package com.yuno.payment.service;

import com.yuno.payment.config.OrchestrationProperties;
import com.yuno.payment.domain.Payment;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.ProviderId;
import com.yuno.payment.dto.CreatePaymentRequest;
import com.yuno.payment.dto.PaymentResponse;
import com.yuno.payment.exception.IdempotencyConflictException;
import com.yuno.payment.exception.PaymentNotFoundException;
import com.yuno.payment.exception.ProviderException;
import com.yuno.payment.provider.PaymentProvider;
import com.yuno.payment.provider.ProviderChargeResult;
import com.yuno.payment.repository.PaymentRepository;
import com.yuno.payment.routing.RoutingEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentOrchestrationService.class);

    private final PaymentRepository paymentRepository;
    private final RoutingEngine routingEngine;
    private final IdempotencyService idempotencyService;
    private final OrchestrationProperties orchestrationProperties;

    public PaymentOrchestrationService(
            PaymentRepository paymentRepository,
            RoutingEngine routingEngine,
            IdempotencyService idempotencyService,
            OrchestrationProperties orchestrationProperties) {
        this.paymentRepository = paymentRepository;
        this.routingEngine = routingEngine;
        this.idempotencyService = idempotencyService;
        this.orchestrationProperties = orchestrationProperties;
    }

    @Transactional
    public PaymentResponse createPayment(String idempotencyKey, CreatePaymentRequest request) {
        Optional<PaymentResponse> cachedResponse = idempotencyService.findCachedResponse(idempotencyKey);
        if (cachedResponse.isPresent()) {
            log.info("Returning cached idempotent response for key {}", idempotencyKey);
            return cachedResponse.get();
        }

        Optional<Payment> existingPayment = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (existingPayment.isPresent()) {
            PaymentResponse response = PaymentResponse.from(existingPayment.get());
            idempotencyService.cacheResponse(idempotencyKey, response);
            return response;
        }

        if (!idempotencyService.tryAcquire(idempotencyKey)) {
            throw new IdempotencyConflictException("A payment with the same idempotency key is already being processed");
        }

        Payment payment = new Payment(
                idempotencyKey,
                request.amount(),
                request.currency(),
                request.paymentMethod()
        );
        paymentRepository.save(payment);
        idempotencyService.cachePaymentId(idempotencyKey, payment.getId());

        try {
            processPayment(payment);
        } catch (RuntimeException exception) {
            idempotencyService.releaseLock(idempotencyKey);
            throw exception;
        }

        Payment savedPayment = paymentRepository.save(payment);
        PaymentResponse response = PaymentResponse.from(savedPayment);
        idempotencyService.cacheResponse(idempotencyKey, response);
        return response;
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPayment(UUID paymentId) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + paymentId));
        return PaymentResponse.from(payment);
    }

    private void processPayment(Payment payment) {
        PaymentProvider primaryProvider = routingEngine.routePrimary(payment.getPaymentMethod());
        payment.markProcessing(primaryProvider.getProviderId());

        try {
            ProviderChargeResult result = executeWithRetry(primaryProvider, payment);
            payment.markSucceeded(result.providerReference());
            return;
        } catch (ProviderException primaryFailure) {
            if (!shouldFailover(payment, primaryProvider.getProviderId(), primaryFailure)) {
                payment.markFailed(primaryFailure.getMessage());
                return;
            }

            PaymentProvider failoverProvider = routingEngine.routeFailover(
                    payment.getPaymentMethod(),
                    primaryProvider.getProviderId()
            );
            payment.markFailoverUsed();
            payment.markProcessing(failoverProvider.getProviderId());
            log.warn(
                    "Failover from {} to {} for payment {}",
                    primaryProvider.getProviderId(),
                    failoverProvider.getProviderId(),
                    payment.getId()
            );

            try {
                ProviderChargeResult result = executeWithRetry(failoverProvider, payment);
                payment.markSucceeded(result.providerReference());
            } catch (ProviderException failoverFailure) {
                payment.markFailed("Primary provider failed: "
                        + primaryFailure.getMessage()
                        + "; Failover failed: "
                        + failoverFailure.getMessage());
            }
        }
    }

    private boolean shouldFailover(Payment payment, ProviderId failedProviderId, ProviderException failure) {
        return orchestrationProperties.failoverEnabled()
                && failure.isRetryable()
                && routingEngine.hasFailover(payment.getPaymentMethod(), failedProviderId);
    }

    private ProviderChargeResult executeWithRetry(PaymentProvider provider, Payment payment) {
        int maxAttempts = orchestrationProperties.maxRetries();
        ProviderException lastException = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            payment.incrementAttemptCount();
            try {
                return provider.charge(payment);
            } catch (ProviderException exception) {
                lastException = exception;
                log.warn(
                        "Attempt {}/{} failed for payment {} via {}: {}",
                        attempt,
                        maxAttempts,
                        payment.getId(),
                        provider.getProviderId(),
                        exception.getMessage()
                );

                if (!exception.isRetryable() || attempt == maxAttempts) {
                    throw exception;
                }

                sleepBeforeRetry();
            }
        }

        throw lastException != null
                ? lastException
                : new ProviderException("Provider charge failed without details", true);
    }

    private void sleepBeforeRetry() {
        try {
            Thread.sleep(orchestrationProperties.retryDelayMs());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ProviderException("Retry interrupted", true, exception);
        }
    }
}
