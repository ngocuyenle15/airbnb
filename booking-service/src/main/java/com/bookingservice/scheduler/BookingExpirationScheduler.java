package com.bookingservice.scheduler;

import com.bookingservice.service.BookingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class BookingExpirationScheduler {
    private final BookingService bookingService;
    private final com.bookingservice.service.RefundOutboxService refundOutboxService;

    @Scheduled(fixedDelayString = "${booking.refund-outbox-delay-ms:30000}")
    public void sendPendingRefunds() {
        int sent = refundOutboxService.sendDue(java.time.LocalDateTime.now(BookingService.BUSINESS_ZONE));
        if (sent > 0) {
            log.info("Sent {} refunds from outbox", sent);
        }
    }

    @Scheduled(fixedDelayString = "${booking.lifecycle-scheduler-delay-ms:300000}")
    public void advanceStayLifecycle() {
        int changed = bookingService.advanceStayLifecycle(java.time.LocalDateTime.now(BookingService.BUSINESS_ZONE));
        if (changed > 0) {
            log.info("Advanced stay lifecycle for {} bookings", changed);
        }
    }

    @Scheduled(fixedDelayString = "${booking.expiration-scheduler-delay-ms:60000}")
    public void expirePendingBookings() {
        int expired = bookingService.expirePendingBookings();
        if (expired > 0) {
            log.info("Expired {} pending bookings", expired);
        }
    }
}
