package com.yuno.payment.provider;

import com.yuno.payment.domain.Payment;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.ProviderId;

public interface PaymentProvider {

    ProviderId getProviderId();

    boolean supports(PaymentMethod paymentMethod);

    ProviderChargeResult charge(Payment payment);
}
