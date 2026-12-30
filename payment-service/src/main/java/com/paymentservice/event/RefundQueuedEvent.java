package com.paymentservice.event;

import java.util.UUID;

/** In-process event: an automatic refund was persisted and must be sent to VNPAY after the commit. */
public record RefundQueuedEvent(UUID refundId) {
}
