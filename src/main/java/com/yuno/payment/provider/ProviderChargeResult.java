package com.yuno.payment.provider;

import com.yuno.payment.domain.ProviderId;

public record ProviderChargeResult(
        ProviderId providerId,
        String providerReference
) {
}
