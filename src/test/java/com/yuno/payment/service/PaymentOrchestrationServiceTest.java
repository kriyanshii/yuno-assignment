package com.yuno.payment.service;

import com.yuno.payment.config.OrchestrationProperties;
import com.yuno.payment.domain.Payment;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.PaymentStatus;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentOrchestrationServiceTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RoutingEngine routingEngine;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private PaymentProvider providerA;

    @Mock
    private PaymentProvider providerB;

    @InjectMocks
    private PaymentOrchestrationService paymentOrchestrationService;

    private OrchestrationProperties orchestrationProperties;

    @BeforeEach
    void setUp() {
        orchestrationProperties = new OrchestrationProperties(3, 0L, true);
        paymentOrchestrationService = new PaymentOrchestrationService(
                paymentRepository,
                routingEngine,
                idempotencyService,
                orchestrationProperties
        );
    }

    @Test
    void createPaymentReturnsCachedIdempotentResponse() {
        PaymentResponse cached = new PaymentResponse(
                UUID.randomUUID(),
                "key-12345678",
                BigDecimal.TEN,
                "USD",
                PaymentMethod.CARD,
                PaymentStatus.SUCCEEDED,
                ProviderId.PROVIDER_A,
                "PA-ref",
                null,
                1,
                false,
                null,
                null
        );
        when(idempotencyService.findCachedResponse("key-12345678")).thenReturn(Optional.of(cached));

        PaymentResponse response = paymentOrchestrationService.createPayment(
                "key-12345678",
                new CreatePaymentRequest(BigDecimal.TEN, "USD", PaymentMethod.CARD)
        );

        assertEquals(cached, response);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void createPaymentProcessesCardPaymentThroughProviderA() {
        CreatePaymentRequest request = new CreatePaymentRequest(new BigDecimal("100.00"), "USD", PaymentMethod.CARD);

        when(idempotencyService.findCachedResponse("key-12345678")).thenReturn(Optional.empty());
        when(paymentRepository.findByIdempotencyKey("key-12345678")).thenReturn(Optional.empty());
        when(idempotencyService.tryAcquire("key-12345678")).thenReturn(true);
        when(routingEngine.routePrimary(PaymentMethod.CARD)).thenReturn(providerA);
        when(providerA.getProviderId()).thenReturn(ProviderId.PROVIDER_A);
        when(providerA.charge(any(Payment.class))).thenReturn(new ProviderChargeResult(ProviderId.PROVIDER_A, "PA-123"));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PaymentResponse response = paymentOrchestrationService.createPayment("key-12345678", request);

        assertEquals(PaymentStatus.SUCCEEDED, response.status());
        assertEquals(ProviderId.PROVIDER_A, response.providerId());
        verify(idempotencyService).cacheResponse(any(), any(PaymentResponse.class));
    }

    @Test
    void createPaymentRetriesAndFailsOverWhenProviderATransientlyFails() {
        CreatePaymentRequest request = new CreatePaymentRequest(new BigDecimal("50.00"), "INR", PaymentMethod.CARD);

        when(idempotencyService.findCachedResponse("key-12345678")).thenReturn(Optional.empty());
        when(paymentRepository.findByIdempotencyKey("key-12345678")).thenReturn(Optional.empty());
        when(idempotencyService.tryAcquire("key-12345678")).thenReturn(true);
        when(routingEngine.routePrimary(PaymentMethod.CARD)).thenReturn(providerA);
        when(routingEngine.hasFailover(PaymentMethod.CARD, ProviderId.PROVIDER_A)).thenReturn(true);
        when(routingEngine.routeFailover(PaymentMethod.CARD, ProviderId.PROVIDER_A)).thenReturn(providerB);
        when(providerA.getProviderId()).thenReturn(ProviderId.PROVIDER_A);
        when(providerB.getProviderId()).thenReturn(ProviderId.PROVIDER_B);
        when(providerA.charge(any(Payment.class)))
                .thenThrow(new ProviderException("transient", true))
                .thenThrow(new ProviderException("transient", true))
                .thenThrow(new ProviderException("transient", true));
        when(providerB.charge(any(Payment.class))).thenReturn(new ProviderChargeResult(ProviderId.PROVIDER_B, "PB-999"));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PaymentResponse response = paymentOrchestrationService.createPayment("key-12345678", request);

        assertEquals(PaymentStatus.SUCCEEDED, response.status());
        assertEquals(ProviderId.PROVIDER_B, response.providerId());
        assertEquals(true, response.failoverUsed());
        verify(providerA, times(3)).charge(any(Payment.class));
        verify(providerB).charge(any(Payment.class));
    }

    @Test
    void createPaymentMarksFailedWhenProviderRejectsPayment() {
        CreatePaymentRequest request = new CreatePaymentRequest(new BigDecimal("20.00"), "USD", PaymentMethod.UPI);

        when(idempotencyService.findCachedResponse("key-12345678")).thenReturn(Optional.empty());
        when(paymentRepository.findByIdempotencyKey("key-12345678")).thenReturn(Optional.empty());
        when(idempotencyService.tryAcquire("key-12345678")).thenReturn(true);
        when(routingEngine.routePrimary(PaymentMethod.UPI)).thenReturn(providerB);
        when(providerB.getProviderId()).thenReturn(ProviderId.PROVIDER_B);
        when(providerB.charge(any(Payment.class))).thenThrow(new ProviderException("rejected", false));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PaymentResponse response = paymentOrchestrationService.createPayment("key-12345678", request);

        assertEquals(PaymentStatus.FAILED, response.status());
        assertEquals("rejected", response.failureReason());
        verify(providerB, times(1)).charge(any(Payment.class));
    }

    @Test
    void createPaymentThrowsConflictWhenIdempotencyLockIsUnavailable() {
        when(idempotencyService.findCachedResponse("key-12345678")).thenReturn(Optional.empty());
        when(paymentRepository.findByIdempotencyKey("key-12345678")).thenReturn(Optional.empty());
        when(idempotencyService.tryAcquire("key-12345678")).thenReturn(false);

        assertThrows(
                IdempotencyConflictException.class,
                () -> paymentOrchestrationService.createPayment(
                        "key-12345678",
                        new CreatePaymentRequest(BigDecimal.ONE, "USD", PaymentMethod.CARD)
                )
        );
    }

    @Test
    void getPaymentThrowsWhenPaymentDoesNotExist() {
        UUID paymentId = UUID.randomUUID();
        when(paymentRepository.findById(paymentId)).thenReturn(Optional.empty());

        assertThrows(PaymentNotFoundException.class, () -> paymentOrchestrationService.getPayment(paymentId));
    }

    @Test
    void getPaymentReturnsExistingPayment() {
        UUID paymentId = UUID.randomUUID();
        Payment payment = new Payment("key-12345678", BigDecimal.TEN, "USD", PaymentMethod.CARD);
        when(paymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));

        PaymentResponse response = paymentOrchestrationService.getPayment(paymentId);

        assertEquals(payment.getId(), response.id());
        ArgumentCaptor<UUID> captor = ArgumentCaptor.forClass(UUID.class);
        verify(paymentRepository).findById(captor.capture());
        assertEquals(paymentId, captor.getValue());
    }
}
