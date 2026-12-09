package com.listingservice.scheduling;

import com.listingservice.service.IListingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * L-3: {@code suspendedUntil} used to be informational only; nothing ever lifted a suspension.
 * This job restores expired suspensions (same rule as the admin unsuspend endpoint).
 * Times use the platform business zone (Asia/Ho_Chi_Minh) so Docker/UTC JVMs never drift 7 hours.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "listing.suspension.expiry-job.enabled", havingValue = "true", matchIfMissing = true)
public class ListingSuspensionExpiryJob {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final IListingService listingService;

    @Scheduled(
            initialDelayString = "${listing.suspension.expiry-job.initial-delay-ms:60000}",
            fixedDelayString = "${listing.suspension.expiry-job.interval-ms:300000}"
    )
    public void liftExpiredSuspensions() {
        try {
            int lifted = listingService.liftExpiredSuspensions(LocalDateTime.now(BUSINESS_ZONE));
            if (lifted > 0) {
                log.info("Lifted {} expired listing suspension(s)", lifted);
            }
        } catch (RuntimeException ex) {
            log.error("Failed to lift expired listing suspensions", ex);
        }
    }
}
