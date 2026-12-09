package com.listingservice.constant;

public enum ListingStatus {
    DRAFT,
    ACTIVE,
    INACTIVE,
    /**
     * Reserved, currently never assigned: there is no host-submission / admin-approval flow. It is
     * still referenced (host status lock in ListingService, frontend ListingStatus type, possibly
     * existing rows), so it is kept rather than removed.
     */
    PENDING_APPROVAL,
    /** Set by admin / booking-service; lifted by admin unsuspend or by ListingSuspensionExpiryJob. */
    SUSPENDED
}
