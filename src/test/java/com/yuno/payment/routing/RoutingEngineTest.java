package com.yuno.payment.routing;

import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.ProviderId;
import com.yuno.payment.provider.PaymentProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RoutingEngineTest {

    private PaymentProvider providerA;
    private PaymentProvider providerB;
    private RoutingEngine routingEngine;

    @BeforeEach
    void setUp() {
        providerA = mock(PaymentProvider.class);
        providerB = mock(PaymentProvider.class);

        when(providerA.getProviderId()).thenReturn(ProviderId.PROVIDER_A);
        when(providerB.getProviderId()).thenReturn(ProviderId.PROVIDER_B);
        when(providerA.supports(PaymentMethod.CARD)).thenReturn(true);
        when(providerB.supports(PaymentMethod.UPI)).thenReturn(true);
        when(providerB.supports(PaymentMethod.CARD)).thenReturn(true);

        routingEngine = new RoutingEngine(List.of(providerA, providerB));
    }

    @Test
    void routesCardPaymentsToProviderA() {
        assertEquals(providerA, routingEngine.routePrimary(PaymentMethod.CARD));
    }

    @Test
    void routesUpiPaymentsToProviderB() {
        assertEquals(providerB, routingEngine.routePrimary(PaymentMethod.UPI));
    }

    @Test
    void supportsFailoverFromProviderAToProviderBForCard() {
        assertTrue(routingEngine.hasFailover(PaymentMethod.CARD, ProviderId.PROVIDER_A));
        assertEquals(providerB, routingEngine.routeFailover(PaymentMethod.CARD, ProviderId.PROVIDER_A));
    }

    @Test
    void doesNotSupportFailoverForUpi() {
        assertFalse(routingEngine.hasFailover(PaymentMethod.UPI, ProviderId.PROVIDER_B));
        assertThrows(
                IllegalStateException.class,
                () -> routingEngine.routeFailover(PaymentMethod.UPI, ProviderId.PROVIDER_B)
        );
    }
}
