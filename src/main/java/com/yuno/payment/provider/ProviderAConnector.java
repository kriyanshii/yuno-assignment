package com.yuno.payment.provider;

import com.yuno.payment.domain.Payment;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.ProviderId;
import com.yuno.payment.exception.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

@Component
public class ProviderAConnector implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(ProviderAConnector.class);

    private final double simulatedFailureRate;

    public ProviderAConnector(
            @Value("${payment.provider-a.failure-rate:0.0}") double simulatedFailureRate) {
        this.simulatedFailureRate = simulatedFailureRate;
    }

    @Override
    public ProviderId getProviderId() {
        return ProviderId.PROVIDER_A;
    }

    @Override
    public boolean supports(PaymentMethod paymentMethod) {
        return paymentMethod == PaymentMethod.CARD;
    }

    @Override
    public ProviderChargeResult charge(Payment payment) {
        log.info("Provider A charging payment {} for {} {}", payment.getId(), payment.getAmount(), payment.getCurrency());
        simulateProviderBehavior("Provider A");
        return new ProviderChargeResult(ProviderId.PROVIDER_A, "PA-" + payment.getId());
    }

    private void simulateProviderBehavior(String providerName) {
        if (simulatedFailureRate <= 0) {
            return;
        }

        double roll = ThreadLocalRandom.current().nextDouble();
        if (roll >= simulatedFailureRate) {
            return;
        }

        if (roll < simulatedFailureRate / 2) {
            throw new ProviderException(providerName + " transient outage", true);
        }
        throw new ProviderException(providerName + " rejected the payment", false);
    }
}
