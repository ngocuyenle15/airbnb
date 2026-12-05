package com.listingservice.service.pricing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * B3: the guest service fee is a platform setting, never a host-editable listing field. Hosts used
 * to send {@code serviceFeePercentage} in the pricing request: 0 removed the platform fee, 100
 * doubled what guests paid. {@link com.listingservice.service.Impl.ListingPricingService} now always
 * stores this value and {@link GuestServiceFeeAlignment} rewrites rows saved before the fix.
 */
@Component
public class GuestServiceFeePolicy {

    private final BigDecimal percentage;

    public GuestServiceFeePolicy(
            @Value("${pricing.guest-service-fee-percentage:15}") BigDecimal percentage) {
        if (percentage == null
                || percentage.signum() < 0
                || percentage.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalStateException(
                    "pricing.guest-service-fee-percentage must be between 0 and 100, got " + percentage);
        }
        this.percentage = percentage;
    }

    public BigDecimal percentage() {
        return percentage;
    }
}
