package com.listingservice.service.pricing;

import com.listingservice.repository.ListingPricingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * B3: rows saved while hosts could set their own service fee keep that value, and the price
 * calculator reads it. On startup every row is aligned with {@link GuestServiceFeePolicy}, so the
 * quote, the stored pricing and what the client displays all agree. Idempotent: a second run
 * updates nothing.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GuestServiceFeeAlignment implements ApplicationRunner {

    private final ListingPricingRepository listingPricingRepository;
    private final GuestServiceFeePolicy guestServiceFeePolicy;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int updated = listingPricingRepository.alignServiceFeePercentage(guestServiceFeePolicy.percentage());
        if (updated > 0) {
            log.warn("Aligned guest service fee to {}% on {} listing pricing row(s)",
                    guestServiceFeePolicy.percentage(), updated);
        }
    }
}
