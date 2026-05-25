package com.yuno.payment.routing;

import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.ProviderId;
import com.yuno.payment.provider.PaymentProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class RoutingEngine {

    private final Map<ProviderId, PaymentProvider> providersById;

    public RoutingEngine(List<PaymentProvider> providers) {
        this.providersById = providers.stream()
                .collect(Collectors.toMap(PaymentProvider::getProviderId, Function.identity()));
    }

    public PaymentProvider routePrimary(PaymentMethod paymentMethod) {
        return switch (paymentMethod) {
            case CARD -> requireProvider(ProviderId.PROVIDER_A);
            case UPI -> requireProvider(ProviderId.PROVIDER_B);
        };
    }

    public PaymentProvider routeFailover(PaymentMethod paymentMethod, ProviderId failedProviderId) {
        if (paymentMethod == PaymentMethod.CARD && failedProviderId == ProviderId.PROVIDER_A) {
            return requireProvider(ProviderId.PROVIDER_B);
        }
        throw new IllegalStateException("No failover provider configured for " + paymentMethod + " after " + failedProviderId);
    }

    public boolean hasFailover(PaymentMethod paymentMethod, ProviderId failedProviderId) {
        if (paymentMethod != PaymentMethod.CARD || failedProviderId != ProviderId.PROVIDER_A) {
            return false;
        }
        PaymentProvider failoverProvider = providersById.get(ProviderId.PROVIDER_B);
        return failoverProvider != null && failoverProvider.supports(paymentMethod);
    }

    private PaymentProvider requireProvider(ProviderId providerId) {
        PaymentProvider provider = providersById.get(providerId);
        if (provider == null) {
            throw new IllegalStateException("Provider not registered: " + providerId);
        }
        return provider;
    }
}
