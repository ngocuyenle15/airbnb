package com.bookingservice.service;

import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.request.BookingFilterType;
import com.bookingservice.dto.request.BatchPublicUserProfileRequest;
import com.bookingservice.dto.request.CancelBookingRequest;
import com.bookingservice.dto.request.ConfirmCancellationQuoteRequest;
import com.bookingservice.dto.request.ConfirmHostCancellationQuoteRequest;
import com.bookingservice.dto.request.CreateBookingRequest;
import com.bookingservice.dto.request.HostCancellationQuoteRequest;
import com.bookingservice.dto.request.ListingBatchRequest;
import com.bookingservice.dto.request.ListingSuspensionRequest;
import com.bookingservice.dto.request.UpdateBookingStatusRequest;
import com.bookingservice.dto.response.BookingDetailResponse;
import com.bookingservice.dto.response.BookingResponse;
import com.bookingservice.dto.response.BookingTripResponse;
import com.bookingservice.dto.response.AdminReservationDetailResponse;
import com.bookingservice.dto.response.AdminReservationSummaryResponse;
import com.bookingservice.dto.response.BookingAvailabilityCalendarResponse;
import com.bookingservice.dto.response.BookingReviewContextResponse;
import com.bookingservice.dto.response.CreateBookingResponse;
import com.bookingservice.dto.response.GuestCancellationQuoteResponse;
import com.bookingservice.dto.response.HostCancellationQuoteResponse;
import com.bookingservice.dto.response.HostReservationsPageResponse;
import com.bookingservice.dto.response.ListingAccessInfoResponse;
import com.bookingservice.dto.response.ListingAvailabilityCheckResponse;
import com.bookingservice.dto.response.ListingPriceQuoteResponse;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.dto.response.PublicUserResponse;
import com.bookingservice.dto.response.ReservationDetailResponse;
import com.bookingservice.dto.response.ReservationResponse;
import com.bookingservice.constant.ListingStatus;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingCancellationQuote;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.entity.ComplaintStatus;
import com.bookingservice.entity.HostCancellationQuote;
import com.bookingservice.entity.HostPenalty;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.exception.HoldExpiredException;
import com.bookingservice.repository.BookingCancellationQuoteRepository;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.HostCancellationQuoteRepository;
import com.bookingservice.repository.client.ActivityClient;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.constant.CurrencyAmounts;
import com.bookingservice.security.ServiceRoles;
import com.bookingservice.security.ServiceTokenProvider;
import com.bookingservice.repository.client.RatingClient;
import com.bookingservice.repository.client.UserClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingService {
    private static final int EXPIRATION_BATCH_SIZE = 100;
    private static final String DEFAULT_CANCELLATION_POLICY_CODE = "FLEXIBLE";
    private static final int GUEST_CANCELLATION_QUOTE_TTL_MINUTES = 10;
    private static final int HOST_CANCELLATION_QUOTE_TTL_MINUTES = 10;
    private static final LocalTime DEFAULT_CHECK_IN_TIME = LocalTime.of(15, 0);
    private static final LocalTime DEFAULT_CHECK_OUT_TIME = LocalTime.of(11, 0);
    private static final UUID ZERO_UUID = new UUID(0L, 0L);
    private static final LocalDate MIN_QUERY_DATE = LocalDate.of(1970, 1, 1);
    private static final LocalDate MAX_QUERY_DATE = LocalDate.of(9999, 12, 31);
    /** Business time zone (same as VNPay vnp_CreateDate). Never use the JVM default zone for dates. */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** B10: one account must not be able to hold many listings calendars without paying. */
    static final int MAX_PENDING_BOOKINGS_PER_GUEST = 3;
    static final int ADMIN_TEXT_SEARCH_MAX_CANDIDATES = 1000;
    /** listing-service and user-service reject batch lookups with more ids than this. */
    static final int DOWNSTREAM_BATCH_LIMIT = 100;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;

    private static final List<ComplaintStatus> OPEN_COMPLAINT_STATUSES = List.of(
            ComplaintStatus.WAITING_HOST_RESPONSE,
            ComplaintStatus.OPEN,
            ComplaintStatus.ESCALATED_TO_ADMIN
    );

    private final BookingRepository bookingRepository;
    private final BookingCancellationQuoteRepository cancellationQuoteRepository;
    private final BookingComplaintRepository complaintRepository;
    private final HostCancellationQuoteRepository hostCancellationQuoteRepository;
    private final ListingClient listingClient;
    private final RatingClient ratingClient;
    private final UserClient userClient;
    private final HostPenaltyService hostPenaltyService;
    private final NotificationEventPublisher notificationEventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ServiceTokenProvider serviceTokenProvider;
    private final RefundOutboxService refundOutboxService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ActivityClient activityClient;

    private record PricingSnapshot(
            BigDecimal nightlyPrice,
            BigDecimal accommodationSubtotal,
            BigDecimal cleaningFee,
            BigDecimal serviceFee,
            BigDecimal taxes,
            BigDecimal totalAmount,
            String currency,
            String cancellationPolicyCode
    ) {
    }

    private record PendingHold(Booking booking, boolean replayed) {
    }

    private record RefundBreakdown(
            BigDecimal accommodationRefund,
            BigDecimal cleaningFeeRefund,
            BigDecimal serviceFeeRefund,
            BigDecimal taxesRefund,
            BigDecimal refundAmount,
            BigDecimal nonRefundableAmount
    ) {
    }

    private record HostCancellationCommitResult(
            Booking booking,
            HostCancellationQuote quote,
            HostPenalty penalty
    ) {
    }

    private LocalDateTime nowBusiness() {
        return LocalDateTime.now(BUSINESS_ZONE);
    }

    private LocalDate todayBusiness() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    private String resolveListingReadToken(Jwt jwt) {
        if (serviceTokenProvider != null) {
            try {
                String token = serviceTokenProvider.bearerToken();
                if (token != null && !token.isBlank()) {
                    return token;
                }
            } catch (RuntimeException ex) {
                log.debug("Falling back to caller JWT for listing read: {}", ex.getMessage());
            }
        }
        return jwt != null ? "Bearer " + jwt.getTokenValue() : "";
    }

    @Transactional(readOnly = true)
    public boolean isListingAvailable(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
        if (listingId == null || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            return false;
        }

        return bookingRepository.findConflictingBookings(listingId, checkIn, checkOut, nowBusiness()).isEmpty();
    }

    @Transactional(readOnly = true)
    public BookingAvailabilityCalendarResponse getListingUnavailableDates(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
        if (listingId == null || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            throw BusinessException.badRequest("listingId and a valid check-in/check-out range are required");
        }

        Set<LocalDate> unavailableDates = new TreeSet<>();
        List<Booking> conflictingBookings = bookingRepository.findConflictingBookings(listingId, checkIn, checkOut, nowBusiness());

        for (Booking booking : conflictingBookings) {
            LocalDate blockedDate = booking.getCheckInDate().isAfter(checkIn)
                    ? booking.getCheckInDate()
                    : checkIn;
            LocalDate blockedUntil = booking.getCheckOutDate().isBefore(checkOut)
                    ? booking.getCheckOutDate()
                    : checkOut;
            while (blockedDate.isBefore(blockedUntil)) {
                unavailableDates.add(blockedDate);
                blockedDate = blockedDate.plusDays(1);
            }
        }

        return BookingAvailabilityCalendarResponse.builder()
                .listingId(listingId)
                .checkIn(checkIn)
                .checkOut(checkOut)
                .unavailableDates(List.copyOf(unavailableDates))
                .build();
    }

    public List<AdminReservationSummaryResponse> getAdminReservations(
            List<BookingStatus> statuses,
            String search,
            LocalDate checkInFrom,
            LocalDate checkInTo,
            String guest,
            String host,
            String listing,
            String bookingCode,
            int page,
            int size
    ) {
        Jwt jwt = currentJwt();
        if (!isAdmin(jwt)) {
            throw BusinessException.forbidden("Admin role is required");
        }

        boolean hasStatuses = statuses != null && !statuses.isEmpty();
        List<BookingStatus> queryStatuses = hasStatuses ? statuses : List.of(BookingStatus.PENDING_PAYMENT);
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        String bearerToken = resolveListingReadToken(jwt);

        if (hasAdminTextFilters(search, guest, host, listing, bookingCode)) {
            // K3: text filters match guest/host/listing names owned by other services, so they run in
            // memory - but only over a bounded, most-recent-first candidate set.
            List<Booking> bookings = bookingRepository.findReservationsForDashboardBounded(
                    ZERO_UUID,
                    false,
                    ZERO_UUID,
                    false,
                    queryStatuses,
                    hasStatuses,
                    checkInFrom != null ? checkInFrom : MIN_QUERY_DATE,
                    checkInFrom != null,
                    checkInTo != null ? checkInTo : MAX_QUERY_DATE,
                    checkInTo != null,
                    PageRequest.of(0, ADMIN_TEXT_SEARCH_MAX_CANDIDATES)
            );
            if (bookings.size() >= ADMIN_TEXT_SEARCH_MAX_CANDIDATES) {
                log.info("Admin reservation text search limited to the {} most recent bookings; narrow the date range", ADMIN_TEXT_SEARCH_MAX_CANDIDATES);
            }

            // A filter on names that could not be loaded would look like "no match": answer 503 instead.
            Map<UUID, ListingResponse> listingMap = fetchListingsForBookings(
                    bearerToken, bookings, hasText(search) || hasText(listing));
            Map<UUID, PublicUserResponse> userMap = fetchUsersForAdminReservations(
                    bookings, hasText(search) || hasText(guest) || hasText(host));

            List<AdminReservationSummaryResponse> filtered = bookings.stream()
                    .map(booking -> mapToAdminReservationSummary(
                            booking,
                            listingMap.get(booking.getListingId()),
                            userMap.get(booking.getGuestId()),
                            userMap.get(booking.getHostId())
                    ))
                    .filter(summary -> matchesAdminReservationFilters(summary, search, guest, host, listing, bookingCode))
                    .toList();

            int fromIndex = Math.min(safePage * safeSize, filtered.size());
            int toIndex = Math.min(fromIndex + safeSize, filtered.size());
            return filtered.subList(fromIndex, toIndex);
        }

        List<Booking> pageBookings = bookingRepository.findAdminReservationsPage(
                queryStatuses,
                hasStatuses,
                checkInFrom != null ? checkInFrom : MIN_QUERY_DATE,
                checkInFrom != null,
                checkInTo != null ? checkInTo : MAX_QUERY_DATE,
                checkInTo != null,
                PageRequest.of(safePage, safeSize)
        ).getContent();

        Map<UUID, ListingResponse> listingMap = fetchListingsForBookings(bearerToken, pageBookings);
        Map<UUID, PublicUserResponse> userMap = fetchUsersForAdminReservations(pageBookings, false);

        return pageBookings.stream()
                .map(booking -> mapToAdminReservationSummary(
                        booking,
                        listingMap.get(booking.getListingId()),
                        userMap.get(booking.getGuestId()),
                        userMap.get(booking.getHostId())
                ))
                .toList();
    }

    private boolean hasAdminTextFilters(String search, String guest, String host, String listing, String bookingCode) {
        return hasText(search)
                || hasText(guest)
                || hasText(host)
                || hasText(listing)
                || hasText(bookingCode);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Transactional(readOnly = true)
    public AdminReservationDetailResponse getAdminReservationDetail(UUID bookingId) {
        Jwt jwt = currentJwt();
        if (!isAdmin(jwt)) {
            throw BusinessException.forbidden("Admin role is required");
        }

        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Reservation not found"));
        ListingResponse listing = fetchListingSafely(resolveListingReadToken(jwt), booking.getListingId());
        PublicUserResponse guest = fetchGuestProfile(booking.getGuestId());
        PublicUserResponse host = fetchHostProfile(booking.getHostId());
        UUID complaintId = complaintRepository.findByBookingIdOrderByCreatedAtDesc(booking.getBookingId())
                .stream()
                .findFirst()
                .map(com.bookingservice.entity.BookingComplaint::getComplaintId)
                .orElse(null);
        List<RefundOutbox> refundOutboxes = refundOutboxService != null
                ? refundOutboxService.findByBookingId(booking.getBookingId())
                : List.of();
        return mapToAdminReservationDetail(booking, listing, guest, host, complaintId, refundOutboxes);
    }

    private boolean matchesAdminReservationFilters(
            AdminReservationSummaryResponse summary,
            String search,
            String guest,
            String host,
            String listing,
            String bookingCode
    ) {
        return matchesAny(summary, search)
                && (matchesValue(summary.getGuestId(), guest) || matchesText(summary.getGuestName(), guest))
                && (matchesValue(summary.getHostId(), host) || matchesText(summary.getHostName(), host))
                && (matchesValue(summary.getListingId(), listing) || matchesText(summary.getListingTitle(), listing))
                && matchesText(summary.getReservationCode(), bookingCode);
    }

    private boolean matchesAny(AdminReservationSummaryResponse summary, String search) {
        if (search == null || search.isBlank()) {
            return true;
        }
        return matchesValue(summary.getBookingId(), search)
                || matchesText(summary.getReservationCode(), search)
                || matchesValue(summary.getListingId(), search)
                || matchesText(summary.getListingTitle(), search)
                || matchesValue(summary.getGuestId(), search)
                || matchesText(summary.getGuestName(), search)
                || matchesValue(summary.getHostId(), search)
                || matchesText(summary.getHostName(), search);
    }

    private boolean matchesValue(UUID value, String query) {
        return query == null || query.isBlank() || (value != null && matchesText(value.toString(), query));
    }

    private boolean matchesText(String value, String query) {
        return query == null || query.isBlank()
                || (value != null && value.toLowerCase().contains(query.trim().toLowerCase()));
    }

    private AdminReservationSummaryResponse mapToAdminReservationSummary(
            Booking booking,
            ListingResponse listing,
            PublicUserResponse guest,
            PublicUserResponse host
    ) {
        return AdminReservationSummaryResponse.builder()
                .bookingId(booking.getBookingId())
                .reservationCode(reservationCode(booking))
                .listingId(booking.getListingId())
                .listingTitle(listing != null ? listing.getTitle() : null)
                .guestId(booking.getGuestId())
                .guestName(guest != null ? guest.getFullName() : null)
                .hostId(booking.getHostId())
                .hostName(host != null ? host.getFullName() : null)
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .status(booking.getStatus())
                .paymentStatus(paymentStatus(booking))
                .totalAmount(booking.getTotalPrice())
                .currency(booking.getCurrency())
                .createdAt(booking.getCreatedAt())
                .riskFlags(adminRiskFlags(booking))
                .build();
    }

    private Map<UUID, PublicUserResponse> fetchUsersForAdminReservations(List<Booking> bookings, boolean required) {
        Set<UUID> userIds = bookings.stream()
                .flatMap(booking -> java.util.stream.Stream.of(booking.getGuestId(), booking.getHostId()))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));

        Map<UUID, PublicUserResponse> userMap = new java.util.HashMap<>();
        for (List<UUID> batch : downstreamBatches(userIds)) {
            try {
                userMap.putAll(fetchUserBatch(batch));
            } catch (RuntimeException ex) {
                log.warn("Failed to batch fetch admin reservation users. userCount={}", batch.size(), ex);
                if (required) {
                    throw BusinessException.downstream("Guest and host names are unavailable. Please try again later.", ex);
                }
            }
        }
        return userMap;
    }

    private Map<UUID, PublicUserResponse> fetchUserBatch(List<UUID> userIds) {
        List<PublicUserResponse> users = userClient.getPublicUsers(new BatchPublicUserProfileRequest(
                userIds.stream().map(UUID::toString).toList()));
        if (users == null) {
            return Map.of();
        }
        return users.stream()
                .filter(user -> user.getKeycloakUserId() != null)
                .collect(Collectors.toMap(
                        user -> UUID.fromString(user.getKeycloakUserId()),
                        Function.identity(),
                        (left, right) -> left));
    }

    private static List<List<UUID>> downstreamBatches(Collection<UUID> ids) {
        List<UUID> all = List.copyOf(ids);
        List<List<UUID>> batches = new ArrayList<>();
        for (int from = 0; from < all.size(); from += DOWNSTREAM_BATCH_LIMIT) {
            batches.add(all.subList(from, Math.min(from + DOWNSTREAM_BATCH_LIMIT, all.size())));
        }
        return batches;
    }

    private ListingResponse fetchListingSafely(String bearerToken, UUID listingId) {
        if (listingId == null) {
            return null;
        }
        try {
            return listingClient.getListingById(bearerToken, listingId).getData();
        } catch (RuntimeException ex) {
            log.warn("Failed to fetch listing {} for admin reservation detail", listingId, ex);
            return null;
        }
    }

    private AdminReservationDetailResponse mapToAdminReservationDetail(
            Booking booking,
            ListingResponse listing,
            PublicUserResponse guest,
            PublicUserResponse host,
            UUID complaintId,
            List<RefundOutbox> refundOutboxes
    ) {
        List<AdminReservationDetailResponse.RefundSummary> refunds = (refundOutboxes == null ? List.<RefundOutbox>of() : refundOutboxes)
                .stream()
                .map(outbox -> AdminReservationDetailResponse.RefundSummary.builder()
                        .refundId(outbox.getId())
                        .status(outbox.getStatus() != null ? outbox.getStatus().name() : null)
                        .amount(outbox.getAmount())
                        .currency(booking.getCurrency())
                        .businessCause(outbox.getBusinessCause())
                        .createdAt(outbox.getCreatedAt())
                        .build())
                .toList();

        List<AdminReservationDetailResponse.TimelineItem> timeline = new ArrayList<>();
        if (booking.getCreatedAt() != null) {
            timeline.add(timelineItem("created", "Booking created", "Reservation request was created.", booking.getCreatedAt()));
        }
        if (booking.getPaidAt() != null) {
            timeline.add(timelineItem("paid", "Payment confirmed", "Payment succeeded and booking was confirmed.", booking.getPaidAt()));
        }
        if (booking.getCheckedInAt() != null) {
            timeline.add(timelineItem("checked-in", "Checked in", "Stay check-in started.", booking.getCheckedInAt()));
        } else {
            timeline.add(timelineItem("check-in", "Scheduled check-in", "Expected start of stay.", resolveScheduledCheckInAt(booking)));
        }
        if (booking.getCheckedOutAt() != null) {
            timeline.add(timelineItem("checked-out", "Checked out", "Stay check-out completed.", booking.getCheckedOutAt()));
        } else {
            timeline.add(timelineItem("check-out", "Scheduled check-out", "Expected end of stay.", resolveScheduledCheckOutAt(booking)));
        }
        if (booking.getCompletedAt() != null) {
            timeline.add(timelineItem("completed", "Booking completed", "Post-checkout review/complaint window closed.", booking.getCompletedAt()));
        }
        if (booking.getCancelledAt() != null) {
            timeline.add(timelineItem("cancelled", "Booking cancelled",
                    booking.getCancellationReason() != null && !booking.getCancellationReason().isBlank()
                            ? booking.getCancellationReason()
                            : "Reservation was cancelled.",
                    booking.getCancelledAt()));
        }

        return AdminReservationDetailResponse.builder()
                .bookingId(booking.getBookingId())
                .reservationCode(reservationCode(booking))
                .status(booking.getStatus())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .checkedInAt(booking.getCheckedInAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .completedAt(booking.getCompletedAt())
                .totalAmount(booking.getTotalPrice())
                .currency(booking.getCurrency())
                .guest(AdminReservationDetailResponse.PartySummary.builder()
                        .id(booking.getGuestId())
                        .name(guest != null ? guest.getFullName() : null)
                        .avatarUrl(guest != null ? guest.getAvatarUrl() : null)
                        .build())
                .host(AdminReservationDetailResponse.PartySummary.builder()
                        .id(booking.getHostId())
                        .name(host != null ? host.getFullName() : null)
                        .avatarUrl(host != null ? host.getAvatarUrl() : null)
                        .build())
                .listing(AdminReservationDetailResponse.ListingSummary.builder()
                        .id(booking.getListingId())
                        .title(listing != null ? listing.getTitle() : null)
                        .city(listing != null ? listing.getCity() : null)
                        .country(listing != null ? listing.getCountry() : null)
                        .status(listing != null && listing.getStatus() != null ? listing.getStatus().name() : null)
                        .build())
                .payment(AdminReservationDetailResponse.PaymentSummary.builder()
                        .paymentIntentId(booking.getPaymentIntentId())
                        .status(paymentStatus(booking))
                        .amount(BigDecimal.valueOf(booking.getTotalPrice()))
                        .currency(booking.getCurrency())
                        .paidAt(booking.getPaidAt())
                        .build())
                .refunds(refunds)
                .timeline(timeline)
                .complaintId(complaintId)
                .build();
    }

    private AdminReservationDetailResponse.TimelineItem timelineItem(
            String key,
            String label,
            String description,
            LocalDateTime occurredAt
    ) {
        return AdminReservationDetailResponse.TimelineItem.builder()
                .key(key)
                .label(label)
                .description(description)
                .occurredAt(occurredAt)
                .build();
    }

    private String reservationCode(Booking booking) {
        return buildReservationCode(booking.getBookingId());
    }

    private String paymentStatus(Booking booking) {
        if (booking.getPaidAt() != null || booking.getStatus() == BookingStatus.CONFIRMED
                || booking.getStatus() == BookingStatus.CHECKED_IN
                || booking.getStatus() == BookingStatus.CHECKED_OUT
                || booking.getStatus() == BookingStatus.COMPLETED) {
            return "PAID";
        }
        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT) {
            return "PAYMENT_PENDING";
        }
        if (booking.getStatus() == BookingStatus.EXPIRED) {
            return "PAYMENT_CANCELLED";
        }
        return null;
    }

    private List<String> adminRiskFlags(Booking booking) {
        List<String> flags = new ArrayList<>();
        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT
                && booking.getExpiresAt() != null
                && booking.getExpiresAt().isBefore(nowBusiness())) {
            flags.add("PAYMENT_EXPIRED");
        }
        if (booking.getStatus() == BookingStatus.CANCELLED_BY_ADMIN) {
            flags.add("ADMIN_CANCELLED");
        }
        return flags;
    }

    @Transactional(readOnly = true)
    public Map<UUID, Boolean> getListingsAvailability(List<UUID> listingIds, LocalDate checkIn, LocalDate checkOut) {
        if (listingIds == null || listingIds.isEmpty()) {
            return Map.of();
        }

        List<UUID> distinctListingIds = listingIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();

        if (distinctListingIds.isEmpty()) {
            return Map.of();
        }

        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            return distinctListingIds.stream()
                    .collect(Collectors.toMap(Function.identity(), ignored -> false));
        }

        Set<UUID> unavailableListingIds = new HashSet<>(
                bookingRepository.findUnavailableListingIds(distinctListingIds, checkIn, checkOut, nowBusiness()));

        return distinctListingIds.stream()
                .collect(Collectors.toMap(Function.identity(), listingId -> !unavailableListingIds.contains(listingId)));
    }

    @Transactional(readOnly = true)
    public boolean hasActiveBookings(UUID listingId) {
        if (listingId == null) {
            return false;
        }

        return bookingRepository.existsActiveBlockingBooking(listingId, nowBusiness());
    }

    public CreateBookingResponse createBooking(CreateBookingRequest request) {
        return createBooking(request, null);
    }

    /**
     * @param idempotencyKey optional checkout key; repeating it returns the hold it already created
     */
    public CreateBookingResponse createBooking(CreateBookingRequest request, String idempotencyKey) {
        Jwt jwt = currentJwt();
        UUID guestId = UUID.fromString(jwt.getSubject());

        if (!request.getCheckOutDate().isAfter(request.getCheckInDate())) {
            throw BusinessException.badRequest("Check-out date must be after check-in date");
        }
        // B9: @FutureOrPresent was commented out and would use the JVM zone anyway.
        LocalDate today = todayBusiness();
        if (request.getCheckInDate().isBefore(today)) {
            throw BusinessException.badRequest("Check-in date must be today or later");
        }
        String bookingKey = normalizeIdempotencyKey(idempotencyKey);
        if (bookingKey != null) {
            // Before the pending limit and the availability checks: the guest's own hold would fail both.
            Booking existing = bookingRepository.findByGuestIdAndIdempotencyKey(guestId, bookingKey).orElse(null);
            if (existing != null) {
                return toCreateBookingResponse(requireReplayable(existing, request), true);
            }
        }
        long pendingForGuest = bookingRepository.countByGuestIdAndStatusAndExpiresAtAfter(
                guestId, BookingStatus.PENDING_PAYMENT, nowBusiness());
        if (pendingForGuest >= MAX_PENDING_BOOKINGS_PER_GUEST) {
            throw BusinessException.conflict("Too many unpaid bookings. Complete or wait for them to expire first.");
        }

        String callerBearer = "Bearer " + jwt.getTokenValue();
        ListingResponse listing = listingClient
                .getListingById(callerBearer, request.getRoomId())
                .getData();
        validateListingApproval(listing, request, guestId);
        validateHostCalendarAvailability(callerBearer, request.getRoomId(), request.getCheckInDate(), request.getCheckOutDate());

        int totalNights = (int) ChronoUnit.DAYS.between(request.getCheckInDate(), request.getCheckOutDate());
        ListingPriceQuoteResponse quote = listingClient.getPriceQuote(
                callerBearer, request.getRoomId(), request.getCheckInDate(), request.getCheckOutDate());
        PricingSnapshot pricing = buildPricingSnapshot(listing, quote, request, totalNights);
        PendingHold hold = createPendingBookingInTransaction(
                request, guestId, listing, pricing, totalNights, bookingKey);
        if (!hold.replayed()) {
            publishBookingEvent("BOOKING_REQUEST_CREATED", hold.booking(), true, false, false);
        }
        return toCreateBookingResponse(hold.booking(), hold.replayed());
    }

    private String normalizeIdempotencyKey(String idempotencyKey) {
        if (!hasText(idempotencyKey)) {
            return null;
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw BusinessException.badRequest("Idempotency-Key is too long");
        }
        return trimmed;
    }

    private Booking requireReplayable(Booking existing, CreateBookingRequest request) {
        boolean sameStay = existing.getListingId().equals(request.getRoomId())
                && existing.getCheckInDate().equals(request.getCheckInDate())
                && existing.getCheckOutDate().equals(request.getCheckOutDate());
        if (!sameStay) {
            throw BusinessException.conflict("Idempotency-Key was already used for a different booking");
        }
        if (existing.getStatus() != BookingStatus.PENDING_PAYMENT
                || existing.getExpiresAt() == null
                || !existing.getExpiresAt().isAfter(nowBusiness())) {
            throw BusinessException.conflict("The booking created with this Idempotency-Key is no longer awaiting payment");
        }
        return existing;
    }

    private CreateBookingResponse toCreateBookingResponse(Booking saved, boolean replayed) {
        long platformFeeAmount = computePlatformFeeAmount(saved);
        long hostAmount = Math.max(0L, saved.getTotalPrice() - platformFeeAmount);
        return CreateBookingResponse.builder()
                .bookingId(saved.getBookingId())
                .hostId(saved.getHostId().toString())
                .status(saved.getStatus())
                .totalAmount(saved.getTotalPrice())
                .platformFeeAmount(platformFeeAmount)
                .hostAmount(hostAmount)
                .currency(saved.getCurrency())
                .expiresAt(saved.getExpiresAt())
                .message(replayed
                        ? "Existing booking returned for the same idempotency key."
                        : "Booking created. Complete payment before it expires.")
                .build();
    }

    private void validateHostCalendarAvailability(
            String bearerToken,
            UUID listingId,
            LocalDate checkIn,
            LocalDate checkOut
    ) {
        ApiResponse<ListingAvailabilityCheckResponse> response = listingClient.checkBookableAvailability(
                bearerToken, listingId, checkIn, checkOut);
        ListingAvailabilityCheckResponse availability = response != null ? response.getData() : null;
        if (availability == null) {
            throw BusinessException.conflict("Unable to verify listing availability for the selected dates");
        }
        if (!availability.isAvailable()) {
            String resolved = availability.resolvedReasonMessage();
            String message = resolved != null && !resolved.isBlank()
                    ? resolved
                    : "Listing is not available for the selected dates";
            throw BusinessException.conflict(message);
        }
    }

    private PendingHold createPendingBookingInTransaction(
            CreateBookingRequest request,
            UUID guestId,
            ListingResponse listing,
            PricingSnapshot pricing,
            int totalNights,
            String idempotencyKey
    ) {
        PendingHold saved = transactionTemplate.execute(status -> {
            if (idempotencyKey != null) {
                // Waits for a concurrent request with the same key, then sees the hold it created.
                bookingRepository.acquireAdvisoryTransactionLock("booking-key:" + guestId + ":" + idempotencyKey);
                Booking existing = bookingRepository.findByGuestIdAndIdempotencyKey(guestId, idempotencyKey).orElse(null);
                if (existing != null) {
                    return new PendingHold(requireReplayable(existing, request), true);
                }
            }
            // Keep advisory lock, conflict check, and insert in one short DB transaction.
            if (!Boolean.TRUE.equals(bookingRepository.tryAcquireListingBookingLock(request.getRoomId().toString()))) {
                throw BusinessException.conflict("Another booking is being processed for this listing. Please try again.");
            }

            List<Booking> conflictingBookings = bookingRepository.findConflictingBookings(
                    request.getRoomId(), request.getCheckInDate(), request.getCheckOutDate(), nowBusiness());
            if (!conflictingBookings.isEmpty()) {
                throw BusinessException.conflict("Listing is not available for the selected dates");
            }

            Booking booking = Booking.builder()
                    .listingId(request.getRoomId())
                    .hostId(UUID.fromString(listing.getHostId()))
                    .guestId(guestId)
                    .idempotencyKey(idempotencyKey)
                    .checkInDate(request.getCheckInDate())
                    .checkOutDate(request.getCheckOutDate())
                    .scheduledCheckInAt(resolveScheduledCheckInAt(listing, request.getCheckInDate()))
                    .scheduledCheckOutAt(resolveScheduledCheckOutAt(listing, request.getCheckOutDate()))
                    .totalNights(totalNights)
                    .nightlyPrice(pricing.nightlyPrice())
                    .accommodationSubtotal(pricing.accommodationSubtotal())
                    .cleaningFee(pricing.cleaningFee())
                    .serviceFee(pricing.serviceFee())
                    .taxes(pricing.taxes())
                    .totalPrice(toPaymentAmount(pricing.totalAmount()))
                    .currency(pricing.currency())
                    .cancellationPolicyCode(pricing.cancellationPolicyCode())
                    .numAdults(adultCount(request.getNumberOfAdults()))
                    .numChildren(safeCount(request.getNumberOfChildren()))
                    .numInfants(safeCount(request.getNumberOfInfants()))
                    .numPets(safeCount(request.getNumberOfPets()))
                    .guestNotes(request.getGuestNotes())
                    .status(BookingStatus.PENDING_PAYMENT)
                    .build();

            return new PendingHold(bookingRepository.save(booking), false);
        });

        if (saved == null) {
            throw new IllegalStateException("Create booking transaction completed without a result");
        }
        return saved;
    }

    @Transactional(noRollbackFor = HoldExpiredException.class)
    public BookingResponse updateBookingStatus(UUID bookingId, UpdateBookingStatusRequest request) {
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));
        if (request.getStatus() == BookingStatus.CANCELLED_BY_HOST) {
            throw BusinessException.conflict("Host cancellation quote is required");
        }
        if (isStayLifecycleStatus(request.getStatus())) {
            throw BusinessException.badRequest("Stay lifecycle status is derived from scheduled check-in/check-out time");
        }

        if (booking.getStatus() == request.getStatus()) {
            if (request.getPaymentIntentId() != null && booking.getPaymentIntentId() == null) {
                booking.setPaymentIntentId(request.getPaymentIntentId());
            }
            return mapToResponse(bookingRepository.save(booking));
        }

        BookingStatus previousStatus = booking.getStatus();
        validateStatusTransition(previousStatus, request.getStatus());
        LocalDateTime now = nowBusiness();

        if (previousStatus == BookingStatus.PENDING_PAYMENT && request.getStatus() == BookingStatus.CONFIRMED) {
            if (booking.getExpiresAt() != null && !booking.getExpiresAt().isAfter(now)) {
                // Written in this transaction, which commits despite the exception (noRollbackFor). A
                // second transaction would wait forever for the row lock this one holds.
                booking.setStatus(BookingStatus.EXPIRED);
                publishBookingEvent("BOOKING_EXPIRED", bookingRepository.save(booking), true, false, false);
                throw new HoldExpiredException("Booking has expired before payment confirmation");
            }
            // Blocking advisory lock serializes payment confirmation with concurrent bookings on the same
            // listing instead of rejecting a valid VNPay callback with a spurious 409.
            bookingRepository.acquireAdvisoryTransactionLock(booking.getListingId().toString());
            List<Booking> conflicts = bookingRepository.findConflictingBookings(
                    booking.getListingId(), booking.getCheckInDate(), booking.getCheckOutDate(), now);
            boolean hasOtherConflict = conflicts != null && conflicts.stream()
                    .anyMatch(other -> other.getBookingId() != null && !other.getBookingId().equals(booking.getBookingId()));
            if (hasOtherConflict) {
                throw BusinessException.conflict("Listing is no longer available for the selected dates");
            }
        }

        booking.setStatus(request.getStatus());

        if (request.getPaymentIntentId() != null) {
            booking.setPaymentIntentId(request.getPaymentIntentId());
        }
        if (request.getStatus() == BookingStatus.CONFIRMED) {
            booking.setPaidAt(now);
        }
        if (request.getStatus() == BookingStatus.CHECKED_IN && booking.getCheckedInAt() == null) {
            booking.setCheckedInAt(now);
        }
        if ((request.getStatus() == BookingStatus.CHECKED_OUT || request.getStatus() == BookingStatus.COMPLETED)
                && booking.getCheckedOutAt() == null) {
            booking.setCheckedOutAt(now);
        }
        if (request.getStatus() == BookingStatus.COMPLETED && booking.getCompletedAt() == null) {
            booking.setCompletedAt(now);
        }
        if (isCancelledStatus(request.getStatus()) && booking.getCancelledAt() == null) {
            booking.setCancelledAt(now);
        }
        if (isCancelledStatus(request.getStatus()) && request.getReason() != null) {
            booking.setCancellationReason(request.getReason());
        }

        Booking saved = bookingRepository.save(booking);
        publishStatusTransitionEvent(previousStatus, saved);
        if (previousStatus != BookingStatus.CONFIRMED && saved.getStatus() == BookingStatus.CONFIRMED) {
            emitBookingActivityAfterCommit(saved);
        }
        return mapToResponse(saved);
    }

    private void emitBookingActivityAfterCommit(Booking booking) {
        if (activityClient == null || serviceTokenProvider == null
                || booking == null || booking.getGuestId() == null || booking.getListingId() == null) {
            return;
        }
        String guestId = booking.getGuestId().toString();
        String listingId = booking.getListingId().toString();
        Runnable send = () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                activityClient.recordActivity(
                        serviceTokenProvider.bearerToken(),
                        new ActivityClient.ActivityRecordRequest(guestId, listingId, "BOOKING")
                );
            } catch (RuntimeException ex) {
                log.warn("Best-effort BOOKING activity recording failed for bookingId={} listingId={}",
                        booking.getBookingId(), listingId, ex);
            }
        });
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            send.run();
                        }
                    });
        } else {
            send.run();
        }
    }

    @Transactional(noRollbackFor = HoldExpiredException.class)
    public BookingResponse updateBookingStatusForCurrentCaller(
            UUID bookingId,
            UpdateBookingStatusRequest request
    ) {
        Jwt jwt = currentJwt();
        if (!isAdmin(jwt) && !isTrustedPaymentClient(jwt)) {
            throw BusinessException.forbidden("Only a trusted service or administrator can update booking status");
        }
        return updateBookingStatus(bookingId, request);
    }

    @Transactional(readOnly = true)
    public BookingResponse getBooking(UUID bookingId) {
        return bookingRepository.findById(bookingId)
                .map(this::mapToResponse)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));
    }

    @Transactional(readOnly = true)
    public BookingResponse getBookingForCurrentCaller(UUID bookingId) {
        Jwt jwt = currentJwt();
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (!isAdmin(jwt)
                && !isTrustedPaymentClient(jwt)
                && !isBookingParticipant(jwt, booking)) {
            // Hide whether a booking UUID exists from unrelated authenticated users.
            throw BusinessException.notFound("Booking not found");
        }

        return mapToResponse(booking);
    }

    public BookingDetailResponse getMyBookingDetail(UUID bookingId) {
        Jwt jwt = currentJwt();
        UUID guestId = UUID.fromString(jwt.getSubject());
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (!booking.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Booking not found");
        }

        ListingResponse listing = fetchListingSafely(resolveListingReadToken(jwt), booking.getListingId());

        PublicUserResponse host = fetchHostProfile(booking.getHostId());
        ListingAccessInfoResponse accessInfo = fetchListingAccessInfo(booking);
        return mapToDetailResponse(booking, listing, host, accessInfo);
    }

    @Transactional(readOnly = true)
    public BookingReviewContextResponse getMyBookingReviewContext(UUID bookingId) {
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (!booking.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Booking not found");
        }

        return BookingReviewContextResponse.builder()
                .bookingId(booking.getBookingId())
                .listingId(booking.getListingId())
                .guestId(booking.getGuestId())
                .hostId(booking.getHostId())
                .status(booking.getStatus())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .scheduledCheckInAt(resolveScheduledCheckInAt(booking))
                .scheduledCheckOutAt(resolveScheduledCheckOutAt(booking))
                .completedAt(booking.getCompletedAt())
                .canReview(canReviewCompletedStay(booking, nowBusiness()))
                .build();
    }

    @Transactional
    public BookingResponse cancelMyBooking(UUID bookingId, CancelBookingRequest request) {
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (!booking.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Booking not found");
        }

        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT
                && booking.getExpiresAt() != null
                && booking.getExpiresAt().isBefore(nowBusiness())) {
            booking.setStatus(BookingStatus.EXPIRED);
            Booking saved = bookingRepository.save(booking);
            publishBookingEvent("BOOKING_EXPIRED", saved, true, false, false);
            return mapToResponse(saved);
        }

        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw BusinessException.conflict("Cancellation quote is required");
        }

        booking.setStatus(BookingStatus.EXPIRED);
        booking.setCancellationReason(request.getReason());
        Booking saved = bookingRepository.save(booking);
        publishBookingEvent("BOOKING_EXPIRED", saved, true, false, false);
        return mapToResponse(saved);
    }

    @Transactional
    public GuestCancellationQuoteResponse requestGuestCancellationQuote(UUID bookingId) {
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        // Kiểm tra xem guest có đủ điều kiện hủy phòng hay không
        validateGuestCancellationEligibility(booking, guestId);

        // Tính toán số tiền refund dựa theo policy mà host chọn
        LocalDateTime now = nowBusiness();
        String policyCode = normalizeCancellationPolicyCode(booking.getCancellationPolicyCode());
        RefundBreakdown breakdown = calculateGuestRefund(booking, policyCode, now);

        // Lưu quote vào DB để quản lý, Quote này có giới hạn thười gian ví dụ 15p
        BookingCancellationQuote quote = cancellationQuoteRepository.save(BookingCancellationQuote.builder()
                .bookingId(booking.getBookingId())
                .guestId(guestId)
                .policyCode(policyCode)
                .currency(booking.getCurrency())
                .accommodationRefund(breakdown.accommodationRefund())
                .cleaningFeeRefund(breakdown.cleaningFeeRefund())
                .serviceFeeRefund(breakdown.serviceFeeRefund())
                .taxesRefund(breakdown.taxesRefund())
                .refundAmount(breakdown.refundAmount())
                .nonRefundableAmount(breakdown.nonRefundableAmount())
                .expiresAt(now.plusMinutes(GUEST_CANCELLATION_QUOTE_TTL_MINUTES))
                .build());

        return mapToGuestCancellationQuoteResponse(quote);
    }

    @Transactional
    public BookingResponse confirmGuestCancellationQuote(UUID bookingId, ConfirmCancellationQuoteRequest request) {
        Jwt jwt = currentJwt();
        UUID guestId = UUID.fromString(jwt.getSubject());
        LocalDateTime now = nowBusiness();

        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));
        validateGuestCancellationEligibility(booking, guestId);

        BookingCancellationQuote quote = cancellationQuoteRepository
                .findByQuoteIdAndBookingIdForUpdate(request.getQuoteId(), bookingId)
                .orElseThrow(() -> BusinessException.notFound("Cancellation quote not found"));

        if (!quote.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Cancellation quote not found");
        }
        if (quote.getConfirmedAt() != null) {
            throw BusinessException.conflict("Cancellation quote has already been used");
        }
        if (!quote.getExpiresAt().isAfter(now)) {
            throw BusinessException.conflict("Cancellation quote has expired");
        }

        booking.setStatus(BookingStatus.CANCELLED_BY_GUEST);
        booking.setCancelledAt(now);
        booking.setCancellationReason(request.getReason());
        quote.setConfirmedAt(now);

        Booking saved = bookingRepository.save(booking);
        publishBookingEvent("BOOKING_CANCELLED_BY_GUEST", saved, true, true, false);
        cancellationQuoteRepository.save(quote);

        if (quote.getRefundAmount().compareTo(BigDecimal.ZERO) > 0) {
            // A1: recorded in this transaction, sent to payment-service after commit.
            refundOutboxService.enqueue(bookingId, quote.getRefundAmount(), platformFeeRefund(quote), "GUEST_CANCELLATION",
                    "Guest cancellation quote " + quote.getQuoteId(), "CANCELLATION_QUOTE", quote.getQuoteId());
            publishRefundCreated(saved, quote.getRefundAmount(), "CANCELLATION_QUOTE", quote.getQuoteId());
        }

        return mapToResponse(saved);
    }

    /** Platform fee part of a guest refund, in the whole units payment-service books the fee in. */
    private BigDecimal platformFeeRefund(BookingCancellationQuote quote) {
        return money(quote.getServiceFeeRefund()).add(money(quote.getTaxesRefund()))
                .setScale(0, RoundingMode.HALF_UP)
                .min(quote.getRefundAmount());
    }

    @Transactional
    public HostCancellationQuoteResponse requestHostCancellationQuote(
            UUID bookingId,
            HostCancellationQuoteRequest request
    ) {
        Jwt jwt = currentJwt();
        UUID hostId = UUID.fromString(jwt.getSubject());
        LocalDateTime now = nowBusiness();
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Reservation not found"));

        validateHostCancellationEligibility(booking, hostId, jwt);

        int penaltyPoints = calculateHostPenaltyPoints(booking, now);
        HostPenaltyService.ThresholdPreview threshold = hostPenaltyService.previewThresholds(booking, now);
        HostCancellationQuote quote = hostCancellationQuoteRepository.save(HostCancellationQuote.builder()
                .bookingId(booking.getBookingId())
                .hostId(booking.getHostId())
                .listingId(booking.getListingId())
                .reasonCode(request.getReasonCode())
                .guestRefundAmount(money(BigDecimal.valueOf(booking.getTotalPrice())))
                .currency(booking.getCurrency())
                .penaltyPoints(penaltyPoints)
                .listingActivePenaltyCount(threshold.listingActivePenaltyCount())
                .hostActivePenaltyCount(threshold.hostActivePenaltyCount())
                .willSuspendListing(threshold.willSuspendListing())
                .listingSuspendedUntil(threshold.listingSuspendedUntil())
                .willMarkHostAdminReview(threshold.willMarkHostAdminReview())
                .expiresAt(now.plusMinutes(HOST_CANCELLATION_QUOTE_TTL_MINUTES))
                .build());

        return mapToHostCancellationQuoteResponse(quote);
    }

    public ReservationDetailResponse confirmHostCancellationQuote(
            UUID bookingId,
            ConfirmHostCancellationQuoteRequest request
    ) {
        Jwt jwt = currentJwt();
        UUID hostId = UUID.fromString(jwt.getSubject());
        LocalDateTime now = nowBusiness();

        HostCancellationCommitResult commitResult = transactionTemplate.execute(status -> {
            Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                    .orElseThrow(() -> BusinessException.notFound("Reservation not found"));

            validateHostCancellationEligibility(booking, hostId, jwt);

            HostCancellationQuote quote = hostCancellationQuoteRepository
                    .findByQuoteIdAndBookingIdForUpdate(request.getQuoteId(), bookingId)
                    .orElseThrow(() -> BusinessException.notFound("Cancellation quote not found"));

            if (!quote.getHostId().equals(booking.getHostId())) {
                throw BusinessException.notFound("Cancellation quote not found");
            }
            if (quote.getConfirmedAt() != null) {
                throw BusinessException.conflict("Cancellation quote has already been used");
            }
            if (!quote.getExpiresAt().isAfter(now)) {
                throw BusinessException.conflict("Cancellation quote has expired");
            }

            // Serialize concurrent host cancellations for the same host so penalty threshold counts never race.
            if (booking.getHostId() != null) {
                bookingRepository.acquireAdvisoryTransactionLock("host-cancel:" + booking.getHostId());
            }
            HostPenaltyService.ThresholdPreview liveThreshold = hostPenaltyService.previewThresholds(booking, now);
            if (liveThreshold != null) {
                quote.setListingActivePenaltyCount(liveThreshold.listingActivePenaltyCount());
                quote.setHostActivePenaltyCount(liveThreshold.hostActivePenaltyCount());
                quote.setWillSuspendListing(liveThreshold.willSuspendListing());
                quote.setListingSuspendedUntil(liveThreshold.listingSuspendedUntil());
                quote.setWillMarkHostAdminReview(liveThreshold.willMarkHostAdminReview());
            }

            booking.setStatus(BookingStatus.CANCELLED_BY_HOST);
            booking.setCancelledAt(now);
            booking.setCancellationReason(resolveHostCancellationReason(request.getReason(), quote));
            quote.setConfirmedAt(now);

            Booking saved = bookingRepository.save(booking);
            HostCancellationQuote savedQuote = hostCancellationQuoteRepository.save(quote);
            publishBookingEvent("BOOKING_CANCELLED_BY_HOST", saved, true, true, false);

            // A1: recorded in this transaction, sent to payment-service after commit.
            refundOutboxService.enqueue(bookingId, savedQuote.getGuestRefundAmount(),
                    BigDecimal.valueOf(computePlatformFeeAmount(saved)), "HOST_CANCELLATION",
                    "Host cancellation quote " + savedQuote.getQuoteId()
                            + ", reason=" + savedQuote.getReasonCode()
                            + ", penaltyPoints=" + savedQuote.getPenaltyPoints(),
                    "CANCELLATION_QUOTE", savedQuote.getQuoteId());
            publishRefundCreated(saved, savedQuote.getGuestRefundAmount(), "CANCELLATION_QUOTE", savedQuote.getQuoteId());
            HostPenalty penalty = hostPenaltyService.createActivePenalty(saved, savedQuote, liveThreshold);
            return new HostCancellationCommitResult(saved, savedQuote, penalty);
        });

        if (commitResult == null) {
            throw new IllegalStateException("Host cancellation transaction completed without a result");
        }

        // Execute downstream HTTP calls outside DB transaction so remote slowness/errors never roll back cancellation.
        applyHostPenaltyThresholdActions(commitResult.quote(), commitResult.penalty());

        ListingResponse listing = fetchListingSafely(resolveListingReadToken(jwt), commitResult.booking().getListingId());
        return mapToReservationDetailResponse(commitResult.booking(), listing, fetchGuestProfile(commitResult.booking().getGuestId()));
    }

    /**
     * B8: stay lifecycle is driven by time, not by API calls. The former checkIn()/checkOut()/complete()
     * delegated to updateBookingStatus(), which rejects every stay status, so they could never succeed
     * and bookings stayed CONFIRMED forever (an admin could still cancel and refund a finished stay).
     * Transition table: CONFIRMED -(check-in time)-> CHECKED_IN -(check-out time)-> CHECKED_OUT
     * -(+COMPLETION_DELAY)-> COMPLETED. Rows are locked (FOR UPDATE) so parallel instances do not race.
     */
    static final java.time.Duration COMPLETION_DELAY = java.time.Duration.ofHours(24);

    @Transactional
    public int advanceStayLifecycle(LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        PageRequest batch = PageRequest.of(0, EXPIRATION_BATCH_SIZE);
        int changed = 0;
        for (Booking booking : bookingRepository.findDueForCheckInForUpdate(now, today, batch)) {
            changed += applySystemTransition(booking, BookingStatus.CHECKED_IN, now);
        }
        for (Booking booking : bookingRepository.findDueForCheckOutForUpdate(now, today, batch)) {
            changed += applySystemTransition(booking, BookingStatus.CHECKED_OUT, now);
        }
        for (Booking booking : bookingRepository.findDueForCompletionForUpdate(now.minus(COMPLETION_DELAY), batch)) {
            changed += applySystemTransition(booking, BookingStatus.COMPLETED, now);
        }
        return changed;
    }

    private int applySystemTransition(Booking booking, BookingStatus target, LocalDateTime now) {
        BookingStatus previous = booking.getStatus();
        validateStatusTransition(previous, target);
        booking.setStatus(target);
        if (target == BookingStatus.CHECKED_IN && booking.getCheckedInAt() == null) {
            booking.setCheckedInAt(now);
        }
        if (target == BookingStatus.CHECKED_OUT && booking.getCheckedOutAt() == null) {
            booking.setCheckedOutAt(now);
        }
        if (target == BookingStatus.COMPLETED && booking.getCompletedAt() == null) {
            booking.setCompletedAt(now);
        }
        Booking saved = bookingRepository.save(booking);
        publishStatusTransitionEvent(previous, saved);
        return 1;
    }

    @Transactional
    public int expirePendingBookings() {
        List<Booking> expired = bookingRepository.findExpiredPendingForUpdate(
                nowBusiness(),
                PageRequest.of(0, EXPIRATION_BATCH_SIZE)
        );
        expired.forEach(booking -> booking.setStatus(BookingStatus.EXPIRED));
        bookingRepository.saveAll(expired);
        expired.forEach(booking -> publishBookingEvent("BOOKING_EXPIRED", booking, true, false, false));
        return expired.size();
    }

    private void validateStatusTransition(BookingStatus currentStatus, BookingStatus newStatus) {
        boolean isValid = switch (currentStatus) {
            case PENDING_PAYMENT -> newStatus == BookingStatus.CONFIRMED
                    || newStatus == BookingStatus.EXPIRED;
            case CONFIRMED -> newStatus == BookingStatus.CHECKED_IN
                    || isCancelledStatus(newStatus);
            case CHECKED_IN -> newStatus == BookingStatus.CHECKED_OUT
                    || newStatus == BookingStatus.CANCELLED_BY_ADMIN;
            case CHECKED_OUT -> newStatus == BookingStatus.COMPLETED;
            case EXPIRED, COMPLETED, CANCELLED_BY_GUEST, CANCELLED_BY_HOST, CANCELLED_BY_ADMIN -> false;
        };

        if (!isValid) {
            throw BusinessException.unprocessable("Invalid booking transition from " + currentStatus + " to " + newStatus);
        }
    }

    private boolean isCancelledStatus(BookingStatus status) {
        return status == BookingStatus.CANCELLED_BY_GUEST
                || status == BookingStatus.CANCELLED_BY_HOST
                || status == BookingStatus.CANCELLED_BY_ADMIN;
    }

    private boolean isStayLifecycleStatus(BookingStatus status) {
        return status == BookingStatus.CHECKED_IN
                || status == BookingStatus.CHECKED_OUT
                || status == BookingStatus.COMPLETED;
    }

    private LocalDateTime resolveScheduledCheckInAt(ListingResponse listing, LocalDate checkInDate) {
        LocalTime checkInTime = DEFAULT_CHECK_IN_TIME;
        if (listing != null && listing.getCheckInStartTime() != null) {
            checkInTime = listing.getCheckInStartTime();
        } else if (listing != null
                && listing.getHouseRules() != null
                && listing.getHouseRules().getCheckInFrom() != null) {
            checkInTime = listing.getHouseRules().getCheckInFrom();
        }
        return checkInDate.atTime(checkInTime);
    }

    private LocalDateTime resolveScheduledCheckOutAt(ListingResponse listing, LocalDate checkOutDate) {
        LocalTime checkOutTime = DEFAULT_CHECK_OUT_TIME;
        if (listing != null && listing.getCheckOutTime() != null) {
            checkOutTime = listing.getCheckOutTime();
        } else if (listing != null
                && listing.getHouseRules() != null
                && listing.getHouseRules().getCheckOutTime() != null) {
            checkOutTime = listing.getHouseRules().getCheckOutTime();
        }
        return checkOutDate.atTime(checkOutTime);
    }

    private LocalDateTime resolveScheduledCheckInAt(Booking booking) {
        return booking.getScheduledCheckInAt() != null
                ? booking.getScheduledCheckInAt()
                : booking.getCheckInDate().atTime(DEFAULT_CHECK_IN_TIME);
    }

    private LocalDateTime resolveScheduledCheckOutAt(Booking booking) {
        return booking.getScheduledCheckOutAt() != null
                ? booking.getScheduledCheckOutAt()
                : booking.getCheckOutDate().atTime(DEFAULT_CHECK_OUT_TIME);
    }

    private LocalDateTime resolveScheduledCheckInAt(ReservationResponse reservation) {
        return reservation.getScheduledCheckInAt() != null
                ? reservation.getScheduledCheckInAt()
                : reservation.getCheckInDate().atTime(DEFAULT_CHECK_IN_TIME);
    }

    private LocalDateTime resolveScheduledCheckOutAt(ReservationResponse reservation) {
        return reservation.getScheduledCheckOutAt() != null
                ? reservation.getScheduledCheckOutAt()
                : reservation.getCheckOutDate().atTime(DEFAULT_CHECK_OUT_TIME);
    }

    private boolean canReviewCompletedStay(Booking booking, LocalDateTime now) {
        return isPaidConfirmedStatus(booking.getStatus())
                && booking.getPaidAt() != null
                && !now.isBefore(resolveScheduledCheckOutAt(booking));
    }

    private boolean isPaidConfirmedStatus(BookingStatus status) {
        return status == BookingStatus.CONFIRMED
                || status == BookingStatus.CHECKED_IN
                || status == BookingStatus.CHECKED_OUT
                || status == BookingStatus.COMPLETED;
    }

    private void validateListingApproval(ListingResponse listing, CreateBookingRequest request, UUID guestId) {
        if (listing == null) {
            throw BusinessException.notFound("Listing not found");
        }
        if (listing.getStatus() == ListingStatus.SUSPENDED) {
            throw BusinessException.conflict("Listing is suspended");
        }
        if (listing.getStatus() != ListingStatus.ACTIVE) {
            throw BusinessException.conflict("Listing is not active");
        }
        if (listing.getHostId() == null || listing.getHostId().isBlank()) {
            throw BusinessException.conflict("Listing host is not payout eligible");
        }
        if (guestId != null && listing.getHostId().trim().equalsIgnoreCase(guestId.toString())) {
            throw BusinessException.badRequest("Hosts cannot book their own listing");
        }
        if (listing.getPricing() == null || listing.getPricing().getBasePrice() == null) {
            throw BusinessException.conflict("Listing pricing is not configured");
        }
        if (listing.getMaxGuests() == null || listing.getMaxGuests() <= 0) {
            throw BusinessException.conflict("Listing capacity is not configured");
        }

        int children = safeCount(request.getNumberOfChildren());
        int stayingGuests = adultCount(request.getNumberOfAdults()) + children;
        if (stayingGuests <= 0) {
            throw BusinessException.badRequest("At least one adult or child is required");
        }
        if (stayingGuests > listing.getMaxGuests()) {
            throw BusinessException.badRequest("Guest count exceeds listing capacity");
        }
        if (children > 0 && listing.getHouseRules() != null && Boolean.FALSE.equals(listing.getHouseRules().getChildrenAllowed())) {
            throw BusinessException.badRequest("Children are not allowed for this listing");
        }

        int pets = safeCount(request.getNumberOfPets());
        boolean petsAllowed = listing.getHouseRules() != null && Boolean.TRUE.equals(listing.getHouseRules().getPetsAllowed());
        if (pets > 0 && !petsAllowed) {
            throw BusinessException.badRequest("Pets are not allowed for this listing");
        }
    }

    /**
     * B5: prices come from listing-service /price-quote (custom/weekend prices, weekly/monthly
     * discount) so the guest is charged exactly what the listing page quoted. Previously this was
     * basePrice x nights. The snapshot is frozen on the booking for refunds.
     */
    private PricingSnapshot buildPricingSnapshot(
            ListingResponse listing,
            ListingPriceQuoteResponse quote,
            CreateBookingRequest request,
            int totalNights
    ) {
        if (quote == null || quote.getBasePrice() == null || quote.getTotalPrice() == null) {
            throw BusinessException.downstream("Listing price quote is unavailable");
        }
        BigDecimal subtotal = money(quote.getBasePrice().subtract(quote.getDiscount() == null ? BigDecimal.ZERO : quote.getDiscount()));
        // Average nightly price actually charged (after discount); used for per-night refund rules.
        BigDecimal nightlyPrice = money(subtotal.divide(BigDecimal.valueOf(Math.max(1, totalNights)), 2, RoundingMode.HALF_UP));
        BigDecimal cleaningFee = money(quote.getCleaningFee());
        BigDecimal serviceFee = money(quote.getServiceFee());
        BigDecimal taxes = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = money(subtotal.add(cleaningFee).add(serviceFee).add(taxes));
        if (total.compareTo(money(quote.getTotalPrice())) != 0) {
            throw BusinessException.downstream("Listing price quote is inconsistent");
        }
        String currency = resolveSnapshotCurrency(listing, request);

        return new PricingSnapshot(
                nightlyPrice,
                subtotal,
                cleaningFee,
                serviceFee,
                taxes,
                total,
                currency,
                resolveCancellationPolicyCode(listing)
        );
    }

    private String resolveCancellationPolicyCode(ListingResponse listing) {
        String code = listing.getCancellationPolicyCode();
        return code == null || code.isBlank()
                ? DEFAULT_CANCELLATION_POLICY_CODE
                : code.trim().toUpperCase();
    }

    private String normalizeCancellationPolicyCode(String code) {
        if (code == null || code.isBlank()) {
            return DEFAULT_CANCELLATION_POLICY_CODE;
        }
        String normalized = code.trim().toUpperCase();
        return switch (normalized) {
            case "FLEXIBLE", "MODERATE", "STRICT" -> normalized;
            default -> DEFAULT_CANCELLATION_POLICY_CODE;
        };
    }

    private void validateGuestCancellationEligibility(Booking booking, UUID guestId) {
        if (!booking.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Booking not found");
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw BusinessException.conflict("Booking cannot be cancelled");
        }
        LocalDateTime scheduledCheckInAt = resolveScheduledCheckInAt(booking);
        if (booking.getCheckedInAt() != null || !nowBusiness().isBefore(scheduledCheckInAt)) {
            throw BusinessException.conflict("Guest cancellation is not available after check-in");
        }
        if (booking.getPaymentIntentId() == null || booking.getPaymentIntentId().isBlank() || booking.getPaidAt() == null) {
            throw BusinessException.conflict("Paid booking is required before cancellation");
        }
        if (complaintRepository.existsByBookingIdAndStatusIn(
                booking.getBookingId(),
                List.of(ComplaintStatus.ESCALATED_TO_ADMIN))) {
            throw BusinessException.conflict("Booking has an active complaint escalated to admin");
        }
    }

    private void validateHostCancellationEligibility(Booking booking, UUID hostId, Jwt jwt) {
        boolean admin = isAdmin(jwt);
        if (!admin && !booking.getHostId().equals(hostId)) {
            throw BusinessException.notFound("Reservation not found");
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw BusinessException.conflict("Reservation cannot be cancelled by host");
        }
        LocalDateTime scheduledCheckInAt = resolveScheduledCheckInAt(booking);
        if (booking.getCheckedInAt() != null || !nowBusiness().isBefore(scheduledCheckInAt)) {
            throw BusinessException.conflict("Host cancellation is not available after check-in");
        }
        if (booking.getPaymentIntentId() == null || booking.getPaymentIntentId().isBlank() || booking.getPaidAt() == null) {
            throw BusinessException.conflict("Paid reservation is required before cancellation");
        }
        if (complaintRepository.existsByBookingIdAndStatusIn(
                booking.getBookingId(),
                List.of(ComplaintStatus.ESCALATED_TO_ADMIN))) {
            throw BusinessException.conflict("Reservation has an active complaint escalated to admin");
        }
    }

    private int calculateHostPenaltyPoints(Booking booking, LocalDateTime now) {
        long hoursUntilCheckIn = ChronoUnit.HOURS.between(now, resolveScheduledCheckInAt(booking));
        if (hoursUntilCheckIn > 24L * 7L) {
            return 1;
        }
        if (hoursUntilCheckIn >= 24L) {
            return 2;
        }
        return 3;
    }

    private String resolveHostCancellationReason(String reason, HostCancellationQuote quote) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isBlank()) {
            return "Host cancellation: " + quote.getReasonCode();
        }
        return "Host cancellation: " + quote.getReasonCode() + " - " + trimmed;
    }

    private void applyHostPenaltyThresholdActions(HostCancellationQuote quote, HostPenalty penalty) {
        if (!Boolean.TRUE.equals(quote.getWillSuspendListing())) {
            return;
        }

        try {
            // Service token: the host's own JWT can never call the admin-only suspend endpoint,
            // so this call always failed with 403 and was swallowed below.
            listingClient.suspendListing(
                    serviceTokenProvider.bearerToken(),
                    quote.getListingId(),
                    ListingSuspensionRequest.builder()
                            .suspendedUntil(quote.getListingSuspendedUntil())
                            .reason("Host cancellation threshold reached for listing penalties")
                            .build()
            );
            publishListingSuspendedNotification(
                    quote.getListingId(),
                    quote.getHostId(),
                    null,
                    "Host cancellation threshold reached for listing penalties",
                    quote.getListingSuspendedUntil()
            );
        } catch (RuntimeException exception) {
            log.warn("Failed to suspend listing {} after host penalty threshold; clearing suspension flag on penalty {}",
                    quote.getListingId(), penalty != null ? penalty.getPenaltyId() : null, exception);
            if (penalty != null) {
                hostPenaltyService.markListingSuspensionFailed(penalty.getPenaltyId());
            }
        }
    }

    private RefundBreakdown calculateGuestRefund(Booking booking, String policyCode, LocalDateTime now) {
        BigDecimal accommodation = snapshotAmount(booking.getAccommodationSubtotal());
        BigDecimal cleaningFee = snapshotAmount(booking.getCleaningFee());
        BigDecimal serviceFee = snapshotAmount(booking.getServiceFee());
        BigDecimal taxes = snapshotAmount(booking.getTaxes());
        BigDecimal totalPaid = money(BigDecimal.valueOf(booking.getTotalPrice()));
        LocalDateTime checkInAt = resolveScheduledCheckInAt(booking);
        long hoursUntilCheckIn = ChronoUnit.HOURS.between(now, checkInAt);

        BigDecimal accommodationRefund;
        BigDecimal cleaningFeeRefund;
        BigDecimal serviceFeeRefund;
        BigDecimal taxesRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        switch (policyCode) {
            case "MODERATE" -> {
                if (hoursUntilCheckIn >= 24L * 5L) {
                    accommodationRefund = accommodation;
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = serviceFee;
                    taxesRefund = taxes;
                } else if (hoursUntilCheckIn >= 24L) {
                    accommodationRefund = money(accommodation.multiply(BigDecimal.valueOf(0.5)));
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                } else {
                    accommodationRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                }
            }
            case "STRICT" -> {
                if (hoursUntilCheckIn >= 24L * 7L) {
                    accommodationRefund = money(accommodation.multiply(BigDecimal.valueOf(0.5)));
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                } else {
                    accommodationRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                }
            }
            default -> {
                if (hoursUntilCheckIn >= 24L) {
                    accommodationRefund = accommodation;
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = serviceFee;
                    taxesRefund = taxes;
                } else {
                    int unusedNights = Math.max(0, safeCount(booking.getTotalNights()) - 1);
                    accommodationRefund = capMoney(
                            snapshotAmount(booking.getNightlyPrice()).multiply(BigDecimal.valueOf(unusedNights)),
                            accommodation
                    );
                    cleaningFeeRefund = cleaningFee;
                    serviceFeeRefund = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                }
            }
        }

        // B1: what is stored on the quote is exactly what payment-service will transfer.
        BigDecimal refundAmount = CurrencyAmounts.roundRefund(capMoney(
                accommodationRefund.add(cleaningFeeRefund).add(serviceFeeRefund).add(taxesRefund),
                totalPaid
        ), booking.getCurrency()).min(totalPaid);
        BigDecimal nonRefundableAmount = money(totalPaid.subtract(refundAmount).max(BigDecimal.ZERO));

        return new RefundBreakdown(
                money(accommodationRefund),
                money(cleaningFeeRefund),
                money(serviceFeeRefund),
                money(taxesRefund),
                refundAmount,
                nonRefundableAmount
        );
    }

    private BigDecimal capMoney(BigDecimal amount, BigDecimal max) {
        BigDecimal normalized = money(amount);
        BigDecimal normalizedMax = money(max);
        if (normalized.compareTo(normalizedMax) > 0) {
            return normalizedMax;
        }
        if (normalized.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return normalized;
    }

    private String resolveSnapshotCurrency(ListingResponse listing, CreateBookingRequest request) {
        String listingCurrency = listing.getPricing() != null ? normalizeCurrency(listing.getPricing().getCurrency()) : null;
        String requestedCurrency = normalizeCurrency(request.getCurrency());
        if (listingCurrency != null && requestedCurrency != null && !listingCurrency.equals(requestedCurrency)) {
            throw BusinessException.badRequest("Requested currency does not match listing pricing currency");
        }
        if (listingCurrency != null) {
            return listingCurrency;
        }
        return requestedCurrency != null ? requestedCurrency : "VND";
    }

    private String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return null;
        }
        return currency.trim().toUpperCase();
    }

    private int safeCount(Integer value) {
        return value != null ? value : 0;
    }

    private int adultCount(Integer value) {
        return value != null ? value : 1;
    }

    private BigDecimal money(BigDecimal value) {
        return (value != null ? value : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal snapshotAmount(BigDecimal value) {
        return money(value);
    }

    private long toPaymentAmount(BigDecimal amount) {
        return amount.setScale(0, RoundingMode.HALF_UP).longValue();
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getBookingsByUserAndStatuses(List<BookingStatus> statuses) {
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        List<Booking> bookings = statuses == null || statuses.isEmpty()
                ? bookingRepository.findByGuestId(guestId)
                : bookingRepository.findByGuestIdAndStatusIn(guestId, statuses);
        return bookings.stream().map(this::mapToResponse).toList();
    }

    public List<BookingTripResponse> getMyBookings(BookingFilterType type) {
        Jwt jwt = currentJwt();
        UUID userId = UUID.fromString(jwt.getSubject());

        LocalDateTime now = nowBusiness();
        List<Booking> bookings = bookingRepository.findBookingsByType(userId, type.name(), now, now.toLocalDate());
        if (bookings.isEmpty()) {
            return List.of();
        }

        Map<UUID, ListingResponse> listingMap = fetchListingsForBookings(resolveListingReadToken(jwt), bookings);

        return bookings.stream()
                .map(booking -> mapToTripResponse(booking, listingMap.get(booking.getListingId())))
                .toList();
    }

    /**
     * Lấy danh sách reservation của một listing cho host/admin.
     *
     * Input: listingId và optional statuses từ dashboard.
     * Xử lý:
     * - Load listing từ Listing Service để biết host sở hữu listing.
     * - Admin được xem tất cả, host chỉ được xem listing có hostId trùng JWT subject.
     * - Query Booking theo listing/status, sau đó enrich guest profile để card có tên/avatar.
     * Output: danh sách ReservationResponse đủ dữ liệu cho list, stats và calendar.
     */
    public List<ReservationResponse> getReservationsByListing(UUID listingId, List<BookingStatus> statuses) {
        Jwt jwt = currentJwt();
        boolean admin = isAdmin(jwt);

        ListingResponse listing = fetchListingSafely(resolveListingReadToken(jwt), listingId);

        if (listing == null) {
            throw BusinessException.notFound("Listing not found");
        }

        UUID hostId = UUID.fromString(listing.getHostId());
        if (!admin && !hostId.toString().equals(jwt.getSubject())) {
            throw BusinessException.forbidden("You cannot manage reservations for this listing");
        }

        List<Booking> bookings = findReservationsForListing(listingId, admin ? null : hostId, null).stream()
                .filter(booking -> bookingMatchesStatusFilter(booking, statuses, nowBusiness()))
                .toList();
        Map<UUID, PublicUserResponse> guestMap = fetchGuestProfiles(bookings);
        return bookings.stream()
                .map(booking -> mapToReservationResponse(booking, listing, guestMap.get(booking.getGuestId())))
                .toList();
    }

    /**
     * Endpoint production cho dashboard reservation của host.
     *
     * Vì sao cần method mới thay vì để frontend tự Promise.all từng listing:
     * - Pagination phải xảy ra sau khi đã gom toàn bộ scope. Nếu client lấy từng listing rồi slice,
     *   page 1/page 2 sẽ phụ thuộc vào số lượng listing và dễ thiếu reservation.
     * - Search/filter phải chạy trên cùng một snapshot dữ liệu backend. Nếu search ở frontend,
     *   host buộc phải tải toàn bộ booking trước, không scale khi portfolio lớn.
     * - Metric/tab count/calendar vẫn cần dữ liệu aggregate ngoài page hiện tại. Response vì vậy trả
     *   cả metadata đã tính sẵn để không downgrade UX cũ.
     *
     * Tradeoff hiện tại:
     * Booking DB chỉ lưu listingId/guestId, còn title/city/guestName nằm ở service khác. Để giữ đúng
     * behavior search cũ, backend phải enrich trước rồi match search. Khi traffic lớn hơn, nên denormalize
     * các field searchable vào Booking read-model hoặc đẩy sang Search Service để pagination được thực hiện
     * trực tiếp bằng DB/search index thay vì lọc trong memory sau bước enrich.
     */
    public HostReservationsPageResponse getHostReservations(
            UUID listingId,
            List<BookingStatus> statuses,
            String search,
            LocalDate dateFrom,
            LocalDate dateTo,
            int page,
            int size
    ) {
        Jwt jwt = currentJwt();
        boolean admin = isAdmin(jwt);
        UUID currentUserId = UUID.fromString(jwt.getSubject());
        String bearerToken = resolveListingReadToken(jwt);

        UUID queryHostId = listingId != null && admin ? null : currentUserId;
        List<Booking> scopeBookings = bookingRepository.findReservationsForDashboard(
                queryHostId != null ? queryHostId : ZERO_UUID,
                queryHostId != null,
                listingId != null ? listingId : ZERO_UUID,
                listingId != null,
                List.of(BookingStatus.PENDING_PAYMENT),
                false,
                dateFrom != null ? dateFrom : MIN_QUERY_DATE,
                dateFrom != null,
                dateTo != null ? dateTo : MAX_QUERY_DATE,
                dateTo != null);

        if (scopeBookings.isEmpty()) {
            if (listingId != null) {
                ensureCanManageListing(bearerToken, listingId, currentUserId, admin);
            }
            return emptyHostReservationsPage(page, size);
        }

        if (search == null || search.trim().isBlank()) {
            return buildHostReservationsPageWithoutSearch(
                    bearerToken,
                    listingId,
                    currentUserId,
                    admin,
                    scopeBookings,
                    statuses,
                    page,
                    size);
        }

        Map<UUID, ListingResponse> listingMap = listingId != null
                ? Map.of(listingId, ensureCanManageListing(bearerToken, listingId, currentUserId, admin))
                : fetchListingsForBookings(bearerToken, scopeBookings, true);

        Map<UUID, PublicUserResponse> guestMap = fetchGuestProfiles(scopeBookings, true);
        List<ReservationResponse> scopedReservations = scopeBookings.stream()
                .map(booking -> mapToReservationResponse(
                        booking,
                        listingMap.get(booking.getListingId()),
                        guestMap.get(booking.getGuestId())
                ))
                .toList();

        List<ReservationResponse> filteredReservations = sortReservationResponses(
                scopedReservations.stream()
                        .filter(reservation -> reservationMatchesQuery(reservation, statuses, search, dateFrom, dateTo))
                        .toList()
        );

        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);
        int fromIndex = Math.min(safePage * safeSize, filteredReservations.size());
        int toIndex = Math.min(fromIndex + safeSize, filteredReservations.size());
        List<ReservationResponse> content = filteredReservations.subList(fromIndex, toIndex);
        int totalPages = filteredReservations.isEmpty()
                ? 1
                : (int) Math.ceil((double) filteredReservations.size() / safeSize);

        return HostReservationsPageResponse.builder()
                .content(content)
                .page(safePage)
                .size(safeSize)
                .totalElements(filteredReservations.size())
                .totalPages(totalPages)
                .stats(buildReservationStats(scopedReservations))
                .statusCounts(buildStatusCounts(scopedReservations))
                .occupiedDates(buildOccupiedDates(filteredReservations))
                .nextReservations(buildNextReservations(filteredReservations))
                .build();
    }

    /**
     * Lấy detail một reservation cho host/admin.
     *
     * Reservation dùng chung entity Booking nên bước quan trọng nhất là kiểm quyền quản lý
     * trước khi enrich dữ liệu listing/guest/payment cho màn detail.
     */
    public ReservationDetailResponse getReservationDetail(UUID reservationId) {
        Jwt jwt = currentJwt();
        Booking booking = bookingRepository.findById(reservationId)
                .orElseThrow(() -> BusinessException.notFound("Reservation not found"));

        ensureCanManageReservation(jwt, booking);

        ListingResponse listing = fetchListingSafely(resolveListingReadToken(jwt), booking.getListingId());
        return mapToReservationDetailResponse(booking, listing, fetchGuestProfile(booking.getGuestId()));
    }

    private List<ListingResponse> resolveReservationScopeListings(
            String bearerToken,
            UUID listingId,
            UUID currentUserId,
            boolean admin
    ) {
        if (listingId != null) {
            ListingResponse listing = listingClient.getListingById(bearerToken, listingId).getData();
            if (listing == null) {
                throw BusinessException.notFound("Listing not found");
            }

            UUID listingHostId = UUID.fromString(listing.getHostId());
            if (!admin && !listingHostId.equals(currentUserId)) {
                throw BusinessException.forbidden("You cannot manage reservations for this listing");
            }

            return List.of(listing);
        }

        /*
         * Scope "All listings" phải được resolve ở backend.
         *
         * Nếu để frontend tự lấy listing rồi gọi reservations theo từng listing, request A của scope cũ
         * có thể về sau request B của scope mới và ghi đè UI. Frontend vẫn có stale guard, nhưng backend
         * aggregation giảm số request cạnh tranh và tạo một boundary rõ: một query dashboard = một response.
         */
        List<ListingResponse> listings = listingClient.getListingsByHost(bearerToken, currentUserId.toString()).getData();
        return listings != null ? listings : List.of();
    }

    private ListingResponse ensureCanManageListing(String bearerToken, UUID listingId, UUID currentUserId, boolean admin) {
        ListingResponse listing = listingClient.getListingById(bearerToken, listingId).getData();
        if (listing == null) {
            throw BusinessException.notFound("Listing not found");
        }

        UUID listingHostId = UUID.fromString(listing.getHostId());
        if (!admin && !listingHostId.equals(currentUserId)) {
            throw BusinessException.forbidden("You cannot manage reservations for this listing");
        }

        return listing;
    }

    private Map<UUID, ListingResponse> fetchListingsForBookings(String bearerToken, List<Booking> bookings) {
        return fetchListingsForBookings(bearerToken, bookings, false);
    }

    private Map<UUID, ListingResponse> fetchListingsForBookings(
            String bearerToken,
            List<Booking> bookings,
            boolean required
    ) {
        List<UUID> listingIds = bookings.stream()
                .map(Booking::getListingId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();

        Map<UUID, ListingResponse> listingMap = new java.util.HashMap<>();
        for (List<UUID> batch : downstreamBatches(listingIds)) {
            try {
                List<ListingResponse> listings = listingClient
                        .getListingsByIds(bearerToken, new ListingBatchRequest(batch))
                        .getData();
                if (listings != null) {
                    listings.forEach(listing -> listingMap.putIfAbsent(listing.getListingId(), listing));
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to batch fetch reservation listings. listingCount={}", batch.size(), ex);
                if (required) {
                    throw BusinessException.downstream("Listing details are unavailable. Please try again later.", ex);
                }
            }
        }
        return listingMap;
    }

    private HostReservationsPageResponse emptyHostReservationsPage(int page, int size) {
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);

        return HostReservationsPageResponse.builder()
                .content(List.of())
                .page(safePage)
                .size(safeSize)
                .totalElements(0)
                .totalPages(1)
                .stats(HostReservationsPageResponse.ReservationStats.builder()
                        .total(0)
                        .pending(0)
                        .arrivalsToday(0)
                        .inHouse(0)
                        .revenue(0)
                        .currency("VND")
                        .build())
                .statusCounts(Map.of(
                        "ALL", 0L,
                        "NEEDS_ATTENTION", 0L,
                        "UPCOMING", 0L,
                        "IN_STAY", 0L,
                        "PAST_STAY", 0L,
                        "CANCELLED", 0L
                ))
                .occupiedDates(List.of())
                .nextReservations(List.of())
                .build();
    }

    private HostReservationsPageResponse buildHostReservationsPageWithoutSearch(
            String bearerToken,
            UUID listingId,
            UUID currentUserId,
            boolean admin,
            List<Booking> scopeBookings,
            List<BookingStatus> statuses,
            int page,
            int size
    ) {
        LocalDateTime now = nowBusiness();
        List<Booking> filteredBookings = scopeBookings.stream()
                .filter(booking -> bookingMatchesStatusFilter(booking, statuses, now))
                .toList();
        List<Booking> sortedBookings = sortReservationBookings(filteredBookings);
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);
        int fromIndex = Math.min(safePage * safeSize, sortedBookings.size());
        int toIndex = Math.min(fromIndex + safeSize, sortedBookings.size());
        List<Booking> contentBookings = sortedBookings.subList(fromIndex, toIndex);
        List<Booking> nextReservationBookings = sortedBookings.stream()
                .filter(this::isNextReservationBooking)
                .limit(4)
                .toList();

        List<Booking> bookingsToEnrich = java.util.stream.Stream
                .concat(contentBookings.stream(), nextReservationBookings.stream())
                .collect(Collectors.collectingAndThen(
                        Collectors.toMap(
                                Booking::getBookingId,
                                Function.identity(),
                                (left, right) -> left,
                                java.util.LinkedHashMap::new),
                        bookingMap -> List.copyOf(bookingMap.values())));
        Map<UUID, ReservationResponse> reservationMap = enrichReservationsByBookingId(
                bearerToken,
                listingId,
                currentUserId,
                admin,
                bookingsToEnrich);

        List<ReservationResponse> content = contentBookings.stream()
                .map(booking -> reservationMap.get(booking.getBookingId()))
                .toList();
        List<ReservationResponse> nextReservations = nextReservationBookings.stream()
                .map(booking -> reservationMap.get(booking.getBookingId()))
                .toList();
        int totalPages = sortedBookings.isEmpty()
                ? 1
                : (int) Math.ceil((double) sortedBookings.size() / safeSize);

        return HostReservationsPageResponse.builder()
                .content(content)
                .page(safePage)
                .size(safeSize)
                .totalElements(sortedBookings.size())
                .totalPages(totalPages)
                .stats(buildReservationStatsFromBookings(scopeBookings))
                .statusCounts(buildStatusCountsFromBookings(scopeBookings))
                .occupiedDates(buildOccupiedDatesFromBookings(sortedBookings))
                .nextReservations(nextReservations)
                .build();
    }

    private Map<UUID, ReservationResponse> enrichReservationsByBookingId(
            String bearerToken,
            UUID listingId,
            UUID currentUserId,
            boolean admin,
            List<Booking> bookings
    ) {
        if (bookings.isEmpty()) {
            return Map.of();
        }

        Map<UUID, ListingResponse> listingMap = listingId != null
                ? Map.of(listingId, ensureCanManageListing(bearerToken, listingId, currentUserId, admin))
                : fetchListingsForBookings(bearerToken, bookings);
        Map<UUID, PublicUserResponse> guestMap = fetchGuestProfiles(bookings);

        return bookings.stream()
                .map(booking -> mapToReservationResponse(
                        booking,
                        listingMap.get(booking.getListingId()),
                        guestMap.get(booking.getGuestId())))
                .collect(Collectors.toMap(
                        ReservationResponse::getReservationId,
                        Function.identity(),
                        (left, right) -> left,
                        java.util.LinkedHashMap::new));
    }

    private Map<UUID, PublicUserResponse> fetchGuestProfiles(List<Booking> bookings) {
        return fetchGuestProfiles(bookings, false);
    }

    private Map<UUID, PublicUserResponse> fetchGuestProfiles(List<Booking> bookings, boolean required) {
        /*
         * Tách loading guest profile khỏi mapping để tránh gọi User Service lặp lại nhiều lần cho cùng
         * một guest trong cùng response. Đây không phải batch API thật, nhưng vẫn giảm N+1 rõ rệt so với
         * cách map từng booking rồi fetch ngay trong lambda.
         */
        Set<UUID> guestIds = bookings.stream()
                .map(Booking::getGuestId)
                .collect(Collectors.toCollection(HashSet::new));

        Map<UUID, PublicUserResponse> guestMap = new java.util.HashMap<>();
        for (List<UUID> batch : downstreamBatches(guestIds)) {
            try {
                guestMap.putAll(fetchUserBatch(batch));
            } catch (RuntimeException ex) {
                log.warn("Failed to batch fetch guest profiles. guestCount={}", batch.size(), ex);
                if (required) {
                    throw BusinessException.downstream("Guest names are unavailable. Please try again later.", ex);
                }
                batch.forEach(guestId -> guestMap.put(guestId, fetchGuestProfile(guestId)));
            }
        }
        return guestMap;
    }

    private boolean reservationMatchesQuery(
            ReservationResponse reservation,
            List<BookingStatus> statuses,
            String search,
            LocalDate dateFrom,
            LocalDate dateTo
    ) {
        if (!reservationMatchesStatusFilter(reservation, statuses, nowBusiness())) {
            return false;
        }

        // Date range dùng rule "stay overlap" giống frontend cũ:
        // checkout trước from hoặc checkin sau to thì nằm ngoài range.
        if (dateFrom != null && reservation.getCheckOutDate().isBefore(dateFrom)) {
            return false;
        }
        if (dateTo != null && reservation.getCheckInDate().isAfter(dateTo)) {
            return false;
        }

        String normalizedSearch = search == null ? "" : search.trim().toLowerCase();
        if (normalizedSearch.isBlank()) {
            return true;
        }

        String searchable = java.util.stream.Stream.of(
                        reservation.getReservationCode(),
                        reservation.getListingTitle(),
                        reservation.getListingCity(),
                        reservation.getListingCountry(),
                        reservation.getGuest() != null ? reservation.getGuest().getFullName() : null,
                        reservation.getStatusDisplayName()
                )
                .filter(value -> value != null && !value.isBlank())
                .collect(Collectors.joining(" "))
                .toLowerCase();

        return searchable.contains(normalizedSearch);
    }

    private boolean bookingMatchesStatusFilter(Booking booking, List<BookingStatus> statuses, LocalDateTime now) {
        if (statuses == null || statuses.isEmpty()) {
            return true;
        }

        return statuses.stream().anyMatch(status -> bookingMatchesStatusFilter(booking, status, now));
    }

    private boolean bookingMatchesStatusFilter(Booking booking, BookingStatus status, LocalDateTime now) {
        if (status == BookingStatus.CONFIRMED) {
            return isPaidConfirmedStatus(booking.getStatus())
                    && now.isBefore(resolveScheduledCheckInAt(booking));
        }
        if (status == BookingStatus.CHECKED_IN) {
            return isPaidConfirmedStatus(booking.getStatus())
                    && !now.isBefore(resolveScheduledCheckInAt(booking))
                    && now.isBefore(resolveScheduledCheckOutAt(booking));
        }
        if (status == BookingStatus.CHECKED_OUT || status == BookingStatus.COMPLETED) {
            return isPaidConfirmedStatus(booking.getStatus())
                    && !now.isBefore(resolveScheduledCheckOutAt(booking));
        }
        return booking.getStatus() == status;
    }

    private boolean reservationMatchesStatusFilter(
            ReservationResponse reservation,
            List<BookingStatus> statuses,
            LocalDateTime now
    ) {
        if (statuses == null || statuses.isEmpty()) {
            return true;
        }

        return statuses.stream().anyMatch(status -> reservationMatchesStatusFilter(reservation, status, now));
    }

    private boolean reservationMatchesStatusFilter(
            ReservationResponse reservation,
            BookingStatus status,
            LocalDateTime now
    ) {
        if (status == BookingStatus.CONFIRMED) {
            return isPaidConfirmedStatus(reservation.getStatus())
                    && now.isBefore(resolveScheduledCheckInAt(reservation));
        }
        if (status == BookingStatus.CHECKED_IN) {
            return isPaidConfirmedStatus(reservation.getStatus())
                    && !now.isBefore(resolveScheduledCheckInAt(reservation))
                    && now.isBefore(resolveScheduledCheckOutAt(reservation));
        }
        if (status == BookingStatus.CHECKED_OUT || status == BookingStatus.COMPLETED) {
            return isPaidConfirmedStatus(reservation.getStatus())
                    && !now.isBefore(resolveScheduledCheckOutAt(reservation));
        }
        return reservation.getStatus() == status;
    }

    private List<ReservationResponse> sortReservationResponses(List<ReservationResponse> reservations) {
        return reservations.stream()
                .sorted(Comparator
                        .comparingInt((ReservationResponse reservation) -> reservationPriority(reservation))
                        .thenComparing(ReservationResponse::getCheckInDate)
                        .thenComparing(ReservationResponse::getCreatedAt, Comparator.reverseOrder()))
                .toList();
    }

    private int reservationPriority(ReservationResponse reservation) {
        LocalDate today = todayBusiness();
        LocalDateTime now = nowBusiness();

        if (reservation.getStatus() == BookingStatus.PENDING_PAYMENT) return 0;
        if (reservationMatchesStatusFilter(reservation, BookingStatus.CHECKED_IN, now)) return 1;
        if (reservationMatchesStatusFilter(reservation, BookingStatus.CONFIRMED, now)
                && reservation.getCheckInDate().isEqual(today)) return 2;
        if (reservationMatchesStatusFilter(reservation, BookingStatus.CONFIRMED, now)) return 3;
        if (reservationMatchesStatusFilter(reservation, BookingStatus.COMPLETED, now)) return 5;
        return 6;
    }

    private List<Booking> sortReservationBookings(List<Booking> bookings) {
        return bookings.stream()
                .sorted(Comparator
                        .comparingInt((Booking booking) -> reservationPriority(booking))
                        .thenComparing(Booking::getCheckInDate)
                        .thenComparing(Booking::getCreatedAt, Comparator.reverseOrder()))
                .toList();
    }

    private int reservationPriority(Booking booking) {
        LocalDate today = todayBusiness();
        LocalDateTime now = nowBusiness();

        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT) return 0;
        if (bookingMatchesStatusFilter(booking, BookingStatus.CHECKED_IN, now)) return 1;
        if (bookingMatchesStatusFilter(booking, BookingStatus.CONFIRMED, now)
                && booking.getCheckInDate().isEqual(today)) return 2;
        if (bookingMatchesStatusFilter(booking, BookingStatus.CONFIRMED, now)) return 3;
        if (bookingMatchesStatusFilter(booking, BookingStatus.COMPLETED, now)) return 5;
        return 6;
    }

    private HostReservationsPageResponse.ReservationStats buildReservationStats(List<ReservationResponse> scopedReservations) {
        LocalDate today = todayBusiness();
        LocalDateTime now = nowBusiness();
        long revenue = scopedReservations.stream()
                .filter(reservation -> reservation.getStatus() == BookingStatus.CONFIRMED
                        || reservation.getStatus() == BookingStatus.CHECKED_IN
                        || reservation.getStatus() == BookingStatus.CHECKED_OUT
                        || reservation.getStatus() == BookingStatus.COMPLETED)
                .mapToLong(ReservationResponse::getTotalAmount)
                .sum();

        return HostReservationsPageResponse.ReservationStats.builder()
                .total(scopedReservations.size())
                .pending(scopedReservations.stream()
                        .filter(reservation -> reservation.getStatus() == BookingStatus.PENDING_PAYMENT)
                        .count())
                .arrivalsToday(scopedReservations.stream()
                        .filter(reservation -> reservation.getCheckInDate().isEqual(today)
                                && isPaidConfirmedStatus(reservation.getStatus())
                                && now.isBefore(resolveScheduledCheckOutAt(reservation)))
                        .count())
                .inHouse(scopedReservations.stream()
                        .filter(reservation -> reservationMatchesStatusFilter(reservation, BookingStatus.CHECKED_IN, now))
                        .count())
                .revenue(revenue)
                .currency(scopedReservations.isEmpty() ? "VND" : scopedReservations.getFirst().getCurrency())
                .build();
    }

    private Map<String, Long> buildStatusCounts(List<ReservationResponse> scopedReservations) {
        /*
         * Count theo tab không bị ảnh hưởng bởi search/date hiện tại để giữ đúng behavior cũ.
         * Nếu count theo filtered result, user sẽ thấy số trên tab thay đổi khi gõ search và dễ hiểu
         * nhầm là scope listing đã mất reservation.
         */
        return Map.of(
                "ALL", (long) scopedReservations.size(),
                "NEEDS_ATTENTION", countStatuses(scopedReservations, BookingStatus.PENDING_PAYMENT),
                "UPCOMING", countReservationPhase(scopedReservations, BookingStatus.CONFIRMED),
                "IN_STAY", countReservationPhase(scopedReservations, BookingStatus.CHECKED_IN),
                "PAST_STAY", countReservationPhase(scopedReservations, BookingStatus.COMPLETED),
                "CANCELLED", countStatuses(
                        scopedReservations,
                        BookingStatus.CANCELLED_BY_GUEST,
                        BookingStatus.CANCELLED_BY_HOST,
                        BookingStatus.CANCELLED_BY_ADMIN,
                        BookingStatus.EXPIRED
                )
        );
    }

    private HostReservationsPageResponse.ReservationStats buildReservationStatsFromBookings(List<Booking> scopeBookings) {
        LocalDate today = todayBusiness();
        LocalDateTime now = nowBusiness();
        long revenue = scopeBookings.stream()
                .filter(booking -> booking.getStatus() == BookingStatus.CONFIRMED
                        || booking.getStatus() == BookingStatus.CHECKED_IN
                        || booking.getStatus() == BookingStatus.CHECKED_OUT
                        || booking.getStatus() == BookingStatus.COMPLETED)
                .mapToLong(Booking::getTotalPrice)
                .sum();

        return HostReservationsPageResponse.ReservationStats.builder()
                .total(scopeBookings.size())
                .pending(scopeBookings.stream()
                        .filter(booking -> booking.getStatus() == BookingStatus.PENDING_PAYMENT)
                        .count())
                .arrivalsToday(scopeBookings.stream()
                        .filter(booking -> booking.getCheckInDate().isEqual(today)
                                && isPaidConfirmedStatus(booking.getStatus())
                                && now.isBefore(resolveScheduledCheckOutAt(booking)))
                        .count())
                .inHouse(scopeBookings.stream()
                        .filter(booking -> bookingMatchesStatusFilter(booking, BookingStatus.CHECKED_IN, now))
                        .count())
                .revenue(revenue)
                .currency(scopeBookings.isEmpty() ? "VND" : scopeBookings.getFirst().getCurrency())
                .build();
    }

    private Map<String, Long> buildStatusCountsFromBookings(List<Booking> scopeBookings) {
        return Map.of(
                "ALL", (long) scopeBookings.size(),
                "NEEDS_ATTENTION", countStatusesFromBookings(scopeBookings, BookingStatus.PENDING_PAYMENT),
                "UPCOMING", countBookingPhase(scopeBookings, BookingStatus.CONFIRMED),
                "IN_STAY", countBookingPhase(scopeBookings, BookingStatus.CHECKED_IN),
                "PAST_STAY", countBookingPhase(scopeBookings, BookingStatus.COMPLETED),
                "CANCELLED", countStatusesFromBookings(
                        scopeBookings,
                        BookingStatus.CANCELLED_BY_GUEST,
                        BookingStatus.CANCELLED_BY_HOST,
                        BookingStatus.CANCELLED_BY_ADMIN,
                        BookingStatus.EXPIRED
                )
        );
    }

    private long countStatusesFromBookings(List<Booking> bookings, BookingStatus... statuses) {
        Set<BookingStatus> acceptedStatuses = Set.of(statuses);
        return bookings.stream()
                .filter(booking -> acceptedStatuses.contains(booking.getStatus()))
                .count();
    }

    private long countBookingPhase(List<Booking> bookings, BookingStatus phaseStatus) {
        LocalDateTime now = nowBusiness();
        return bookings.stream()
                .filter(booking -> bookingMatchesStatusFilter(booking, phaseStatus, now))
                .count();
    }

    private long countStatuses(List<ReservationResponse> reservations, BookingStatus... statuses) {
        Set<BookingStatus> acceptedStatuses = Set.of(statuses);
        return reservations.stream()
                .filter(reservation -> acceptedStatuses.contains(reservation.getStatus()))
                .count();
    }

    private long countReservationPhase(List<ReservationResponse> reservations, BookingStatus phaseStatus) {
        LocalDateTime now = nowBusiness();
        return reservations.stream()
                .filter(reservation -> reservationMatchesStatusFilter(reservation, phaseStatus, now))
                .count();
    }

    private List<LocalDate> buildOccupiedDates(List<ReservationResponse> filteredReservations) {
        List<LocalDate> dates = new ArrayList<>();

        filteredReservations.stream()
                .filter(reservation -> !isCancelledStatus(reservation.getStatus())
                        && reservation.getStatus() != BookingStatus.EXPIRED)
                .forEach(reservation -> {
                    LocalDate cursor = reservation.getCheckInDate();
                    int guard = 0;
                    while (cursor.isBefore(reservation.getCheckOutDate()) && guard < 60) {
                        dates.add(cursor);
                        cursor = cursor.plusDays(1);
                        guard += 1;
                    }
                });

        return dates;
    }

    private List<LocalDate> buildOccupiedDatesFromBookings(List<Booking> bookings) {
        List<LocalDate> dates = new ArrayList<>();

        bookings.stream()
                .filter(booking -> !isCancelledStatus(booking.getStatus())
                        && booking.getStatus() != BookingStatus.EXPIRED)
                .forEach(booking -> {
                    LocalDate cursor = booking.getCheckInDate();
                    int guard = 0;
                    while (cursor.isBefore(booking.getCheckOutDate()) && guard < 60) {
                        dates.add(cursor);
                        cursor = cursor.plusDays(1);
                        guard += 1;
                    }
                });

        return dates;
    }

    private List<ReservationResponse> buildNextReservations(List<ReservationResponse> filteredReservations) {
        LocalDateTime now = nowBusiness();

        return filteredReservations.stream()
                .filter(reservation -> !isCancelledStatus(reservation.getStatus())
                        && reservation.getStatus() != BookingStatus.EXPIRED
                        && now.isBefore(resolveScheduledCheckOutAt(reservation)))
                .limit(4)
                .toList();
    }

    private boolean isNextReservationBooking(Booking booking) {
        LocalDateTime now = nowBusiness();

        return !isCancelledStatus(booking.getStatus())
                && booking.getStatus() != BookingStatus.EXPIRED
                && now.isBefore(resolveScheduledCheckOutAt(booking));
    }

    private BookingResponse mapToResponse(Booking booking) {
        long secondsUntilExpiry = 0;
        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT && booking.getExpiresAt() != null) {
            secondsUntilExpiry = Math.max(0, ChronoUnit.SECONDS.between(nowBusiness(), booking.getExpiresAt()));
        }

        long platformFeeAmount = computePlatformFeeAmount(booking);
        long hostAmount = Math.max(0L, booking.getTotalPrice() - platformFeeAmount);
        boolean hasOpenComplaint = booking.getBookingId() != null
                && complaintRepository.existsByBookingIdAndStatusIn(
                        booking.getBookingId(), OPEN_COMPLAINT_STATUSES);
        // Never-paid bookings have no refunds: skip the lookup.
        boolean hasUnsentRefund = booking.getStatus() != BookingStatus.PENDING_PAYMENT
                && booking.getStatus() != BookingStatus.EXPIRED
                && refundOutboxService.hasUnsentRefund(booking.getBookingId());

        return BookingResponse.builder()
                .id(booking.getBookingId())
                .roomId(booking.getListingId())
                .userId(booking.getGuestId())
                .hostId(booking.getHostId())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .scheduledCheckInAt(resolveScheduledCheckInAt(booking))
                .scheduledCheckOutAt(resolveScheduledCheckOutAt(booking))
                .totalNights(booking.getTotalNights())
                .totalAmount(booking.getTotalPrice())
                .platformFeeAmount(platformFeeAmount)
                .hostAmount(hostAmount)
                .hasOpenComplaint(hasOpenComplaint)
                .hasUnsentRefund(hasUnsentRefund)
                .currency(booking.getCurrency())
                .status(booking.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(booking.getStatus()))
                .paymentIntentId(booking.getPaymentIntentId())
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .paidAt(booking.getPaidAt())
                .checkedInAt(booking.getCheckedInAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .completedAt(booking.getCompletedAt())
                .cancelledAt(booking.getCancelledAt())
                .guestCount(booking.getNumAdults())
                .guestNotes(booking.getGuestNotes())
                .secondsUntilExpiry(secondsUntilExpiry)
                .build();
    }

    static long computePlatformFeeAmount(Booking booking) {
        BigDecimal serviceFee = booking.getServiceFee() != null ? booking.getServiceFee() : BigDecimal.ZERO;
        BigDecimal taxes = booking.getTaxes() != null ? booking.getTaxes() : BigDecimal.ZERO;
        long totalFee = serviceFee.add(taxes).setScale(0, RoundingMode.HALF_UP).longValue();
        if (totalFee < 0L) {
            return 0L;
        }
        return Math.min(totalFee, booking.getTotalPrice());
    }

    private BookingTripResponse mapToTripResponse(Booking booking, ListingResponse listing) {
        return BookingTripResponse.builder()
                .bookingId(booking.getBookingId())
                .listingId(booking.getListingId())
                .hostId(booking.getHostId())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .totalNights(booking.getTotalNights())
                .totalAmount(booking.getTotalPrice())
                .currency(booking.getCurrency())
                .status(booking.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(booking.getStatus()))
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .paidAt(booking.getPaidAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .numAdults(booking.getNumAdults())
                .numChildren(booking.getNumChildren())
                .numInfants(booking.getNumInfants())
                .numPets(booking.getNumPets())
                .title(listing != null ? listing.getTitle() : null)
                .city(listing != null ? listing.getCity() : null)
                .country(listing != null ? listing.getCountry() : null)
                .basePrice(listing != null && listing.getPricing() != null && listing.getPricing().getBasePrice() != null
                        ? listing.getPricing().getBasePrice().longValue()
                        : null)
                .coverImageUrl(resolveCoverImage(listing))
                .tripLabel(resolveTripLabel(booking))
                .build();
    }

    private GuestCancellationQuoteResponse mapToGuestCancellationQuoteResponse(BookingCancellationQuote quote) {
        return GuestCancellationQuoteResponse.builder()
                .quoteId(quote.getQuoteId())
                .bookingId(quote.getBookingId())
                .refundAmount(quote.getRefundAmount())
                .nonRefundableAmount(quote.getNonRefundableAmount())
                .accommodationRefund(quote.getAccommodationRefund())
                .cleaningFeeRefund(quote.getCleaningFeeRefund())
                .serviceFeeRefund(quote.getServiceFeeRefund())
                .taxesRefund(quote.getTaxesRefund())
                .currency(quote.getCurrency())
                .policyCode(quote.getPolicyCode())
                .expiresAt(quote.getExpiresAt())
                .build();
    }

    private HostCancellationQuoteResponse mapToHostCancellationQuoteResponse(HostCancellationQuote quote) {
        return HostCancellationQuoteResponse.builder()
                .quoteId(quote.getQuoteId())
                .bookingId(quote.getBookingId())
                .reasonCode(quote.getReasonCode())
                .guestRefundAmount(quote.getGuestRefundAmount())
                .currency(quote.getCurrency())
                .penaltyPoints(quote.getPenaltyPoints())
                .thresholdResult(HostCancellationQuoteResponse.ThresholdResult.builder()
                        .listingActivePenaltyCount(quote.getListingActivePenaltyCount())
                        .hostActivePenaltyCount(quote.getHostActivePenaltyCount())
                        .willSuspendListing(quote.getWillSuspendListing())
                        .listingSuspendedUntil(quote.getListingSuspendedUntil())
                        .willMarkHostAdminReview(quote.getWillMarkHostAdminReview())
                        .build())
                .expiresAt(quote.getExpiresAt())
                .build();
    }

    private ReservationResponse mapToReservationResponse(
            Booking booking,
            ListingResponse listing,
            PublicUserResponse guest
    ) {
        // Mapping list card: kết hợp dữ liệu Booking với listing/guest summary để frontend không cần gọi detail cho từng row.
        return ReservationResponse.builder()
                .reservationId(booking.getBookingId())
                .reservationCode(buildReservationCode(booking.getBookingId()))
                .listingId(booking.getListingId())
                .hostId(booking.getHostId())
                .guestId(booking.getGuestId())
                .guest(mapGuestSummary(booking.getGuestId(), guest))
                .listingTitle(listing != null ? listing.getTitle() : null)
                .listingCity(listing != null ? listing.getCity() : null)
                .listingCountry(listing != null ? listing.getCountry() : null)
                .listingCoverImageUrl(resolveCoverImage(listing))
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .scheduledCheckInAt(resolveScheduledCheckInAt(booking))
                .scheduledCheckOutAt(resolveScheduledCheckOutAt(booking))
                .totalNights(booking.getTotalNights())
                .totalAmount(booking.getTotalPrice())
                .currency(booking.getCurrency())
                .status(booking.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(booking.getStatus()))
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .paidAt(booking.getPaidAt())
                .checkedInAt(booking.getCheckedInAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .completedAt(booking.getCompletedAt())
                .cancelledAt(booking.getCancelledAt())
                .numAdults(booking.getNumAdults())
                .numChildren(booking.getNumChildren())
                .numInfants(booking.getNumInfants())
                .numPets(booking.getNumPets())
                .guestNotes(booking.getGuestNotes())
                .build();
    }

    private ReservationDetailResponse mapToReservationDetailResponse(
            Booking booking,
            ListingResponse listing,
            PublicUserResponse guest
    ) {
        // Mapping detail: dữ liệu Booking là nguồn truth, còn listing/guest/payment là enrichment phục vụ UI host dashboard.
        return ReservationDetailResponse.builder()
                .reservationId(booking.getBookingId())
                .reservationCode(buildReservationCode(booking.getBookingId()))
                .listingId(booking.getListingId())
                .hostId(booking.getHostId())
                .guestId(booking.getGuestId())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .scheduledCheckInAt(resolveScheduledCheckInAt(booking))
                .scheduledCheckOutAt(resolveScheduledCheckOutAt(booking))
                .totalNights(booking.getTotalNights())
                .status(booking.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(booking.getStatus()))
                .currency(booking.getCurrency())
                .totalAmount(booking.getTotalPrice())
                .paymentIntentId(booking.getPaymentIntentId())
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .paidAt(booking.getPaidAt())
                .checkedInAt(booking.getCheckedInAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .completedAt(booking.getCompletedAt())
                .cancelledAt(booking.getCancelledAt())
                .cancellationReason(booking.getCancellationReason())
                .numAdults(booking.getNumAdults())
                .numChildren(booking.getNumChildren())
                .numInfants(booking.getNumInfants())
                .numPets(booking.getNumPets())
                .guestNotes(booking.getGuestNotes())
                .listing(mapReservationListingSummary(listing))
                .guest(mapGuestSummary(booking.getGuestId(), guest))
                .payment(mapReservationPaymentSummary(booking))
                .build();
    }

    private ReservationResponse.GuestSummary mapGuestSummary(UUID fallbackGuestId, PublicUserResponse guest) {
        // User Service có thể lỗi hoặc thiếu profile; fallback vẫn giúp UI render được reservation thay vì fail toàn bộ response.
        if (guest == null) {
            return ReservationResponse.GuestSummary.builder()
                    .keycloakUserId(fallbackGuestId != null ? fallbackGuestId.toString() : null)
                    .fullName("Guest")
                    .build();
        }

        return ReservationResponse.GuestSummary.builder()
                .userId(guest.getUserId())
                .keycloakUserId(guest.getKeycloakUserId())
                .fullName(guest.getFullName())
                .avatarUrl(guest.getAvatarUrl())
                .build();
    }

    private ReservationDetailResponse.ListingSummary mapReservationListingSummary(ListingResponse listing) {
        if (listing == null) {
            return null;
        }

        return ReservationDetailResponse.ListingSummary.builder()
                .listingId(listing.getListingId())
                .title(listing.getTitle())
                .description(listing.getDescription())
                .propertyType(listing.getPropertyType())
                .roomType(listing.getRoomType())
                .address(listing.getAddress())
                .city(listing.getCity())
                .state(listing.getState())
                .country(listing.getCountry())
                .postalCode(listing.getPostalCode())
                .latitude(listing.getLatitude())
                .longitude(listing.getLongitude())
                .maxGuests(listing.getMaxGuests())
                .numBedrooms(listing.getNumBedrooms())
                .numBeds(listing.getNumBeds())
                .numBathrooms(listing.getNumBathrooms())
                .checkInStartTime(listing.getCheckInStartTime())
                .checkInEndTime(listing.getCheckInEndTime())
                .checkOutTime(listing.getCheckOutTime())
                .photos(listing.getPhotos())
                .amenities(listing.getAmenities())
                .houseRules(listing.getHouseRules())
                .build();
    }

    private ReservationDetailResponse.PaymentSummary mapReservationPaymentSummary(Booking booking) {
        return ReservationDetailResponse.PaymentSummary.builder()
                .totalAmount(BigDecimal.valueOf(booking.getTotalPrice()))
                .accommodationAmount(snapshotAmount(booking.getAccommodationSubtotal()))
                .cleaningFee(snapshotAmount(booking.getCleaningFee()))
                .serviceFee(snapshotAmount(booking.getServiceFee()))
                .taxes(snapshotAmount(booking.getTaxes()))
                .currency(booking.getCurrency())
                .providerTransactionReference(booking.getPaymentIntentId())
                .paymentStatus(resolvePaymentStatus(booking, fetchRefundOverview(booking)))
                .build();
    }

    private BookingDetailResponse mapToDetailResponse(
            Booking booking,
            ListingResponse listing,
            PublicUserResponse host,
            ListingAccessInfoResponse accessInfo
    ) {
        return BookingDetailResponse.builder()
                .bookingId(booking.getBookingId())
                .reservationCode(buildReservationCode(booking.getBookingId()))
                .listingId(booking.getListingId())
                .guestId(booking.getGuestId())
                .hostId(booking.getHostId())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .scheduledCheckInAt(resolveScheduledCheckInAt(booking))
                .scheduledCheckOutAt(resolveScheduledCheckOutAt(booking))
                .totalNights(booking.getTotalNights())
                .status(booking.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(booking.getStatus()))
                .currency(booking.getCurrency())
                .createdAt(booking.getCreatedAt())
                .expiresAt(booking.getExpiresAt())
                .paidAt(booking.getPaidAt())
                .checkedInAt(booking.getCheckedInAt())
                .checkedOutAt(booking.getCheckedOutAt())
                .completedAt(booking.getCompletedAt())
                .paymentIntentId(booking.getPaymentIntentId())
                .numAdults(booking.getNumAdults())
                .numChildren(booking.getNumChildren())
                .numInfants(booking.getNumInfants())
                .numPets(booking.getNumPets())
                .guestNotes(booking.getGuestNotes())
                .listing(mapListingSummary(listing, booking.getStatus()))
                .host(mapHostSummary(booking.getHostId(), host))
                .accessInfo(buildAccessInfo(listing, accessInfo, isAccessInfoVisible(booking.getStatus())))
                .payment(buildPaymentSummary(booking))
                .cancellationPolicy(buildCancellationPolicy(booking))
                .reviewSummary(buildReviewSummary(booking))
                .build();
    }

    private BookingDetailResponse.ListingStaySummary mapListingSummary(ListingResponse listing, BookingStatus status) {
        if (listing == null) {
            return null;
        }
        boolean revealExactLocation = isAccessInfoVisible(status);

        return BookingDetailResponse.ListingStaySummary.builder()
                .listingId(listing.getListingId())
                .title(listing.getTitle())
                .description(listing.getDescription())
                .propertyType(listing.getPropertyType())
                .roomType(listing.getRoomType())
                .address(revealExactLocation ? listing.getAddress() : null)
                .city(listing.getCity())
                .state(listing.getState())
                .country(listing.getCountry())
                .postalCode(revealExactLocation ? listing.getPostalCode() : null)
                .latitude(revealExactLocation ? listing.getLatitude() : null)
                .longitude(revealExactLocation ? listing.getLongitude() : null)
                .maxGuests(listing.getMaxGuests())
                .numBedrooms(listing.getNumBedrooms())
                .numBeds(listing.getNumBeds())
                .numBathrooms(listing.getNumBathrooms())
                .checkInStartTime(listing.getCheckInStartTime())
                .checkInEndTime(listing.getCheckInEndTime())
                .checkOutTime(listing.getCheckOutTime())
                .photos(listing.getPhotos())
                .amenities(listing.getAmenities())
                .houseRules(listing.getHouseRules())
                .build();
    }

    private BookingDetailResponse.HostSummary mapHostSummary(UUID fallbackHostId, PublicUserResponse host) {
        if (host == null) {
            return BookingDetailResponse.HostSummary.builder()
                    .keycloakUserId(fallbackHostId != null ? fallbackHostId.toString() : null)
                    .fullName("Host")
                    .superHost(false)
                    .build();
        }

        return BookingDetailResponse.HostSummary.builder()
                .keycloakUserId(host.getKeycloakUserId())
                .userId(host.getUserId())
                .fullName(host.getFullName())
                .avatarUrl(host.getAvatarUrl())
                .superHost(Boolean.TRUE.equals(host.getSuperHost()))
                .joinedAt(host.getJoinedAt())
                .build();
    }

    private BookingDetailResponse.CancellationPolicy buildCancellationPolicy(Booking booking) {
        boolean refundable = booking.getStatus() == BookingStatus.CONFIRMED
                || booking.getStatus() == BookingStatus.PENDING_PAYMENT;
        String policyCode = normalizeCancellationPolicyCode(booking.getCancellationPolicyCode());

        return BookingDetailResponse.CancellationPolicy.builder()
                .type(refundable ? policyCode : "Not refundable")
                .description(refundable
                        ? cancellationPolicyDescription(policyCode)
                        : "This reservation is no longer eligible for automatic refund.")
                .refundable(refundable)
                .build();
    }

    private String cancellationPolicyDescription(String policyCode) {
        return switch (normalizeCancellationPolicyCode(policyCode)) {
            case "FLEXIBLE" -> "At least 24 hours before check-in: 100% accommodation, cleaning fee, and service fee are refunded. Less than 24 hours before check-in: unused nights excluding the first night and cleaning fee are refunded; service fee is not refunded.";
            case "MODERATE" -> "At least 5 days before check-in: 100% accommodation, cleaning fee, and service fee are refunded. At least 24 hours and less than 5 days before check-in: 50% accommodation and 100% cleaning fee are refunded; service fee is not refunded. Less than 24 hours before check-in: cleaning fee only is refunded.";
            case "STRICT" -> "At least 7 days before check-in: 50% accommodation and 100% cleaning fee are refunded; service fee is not refunded. Less than 7 days before check-in: cleaning fee only is refunded.";
            default -> "Cancel before check-in to request a refund according to the host policy.";
        };
    }

    private BookingDetailResponse.ReviewSummary buildReviewSummary(Booking booking) {
        try {
            Map<String, Object> summary = ratingClient.getListingRatingSummary(booking.getListingId().toString());
            BigDecimal averageRating = toSummaryBigDecimal(summary.get("overallRating"));
            int reviewCount = toSummaryInt(summary.get("reviewCount"));

            return BookingDetailResponse.ReviewSummary.builder()
                    .averageRating(averageRating)
                    .reviewCount(reviewCount)
                    .build();
        } catch (RuntimeException exception) {
            log.warn("Failed to fetch rating summary listingId={}", booking.getListingId(), exception);
            return BookingDetailResponse.ReviewSummary.builder()
                    .averageRating(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                    .reviewCount(0)
                    .build();
        }
    }

    private BigDecimal toSummaryBigDecimal(Object value) {
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text).setScale(2, RoundingMode.HALF_UP);
            } catch (NumberFormatException ignored) {
                return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            }
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private int toSummaryInt(Object value) {
        long parsed = 0L;
        if (value instanceof Number number) {
            parsed = number.longValue();
        } else if (value instanceof String text && !text.isBlank()) {
            try {
                parsed = Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                parsed = 0L;
            }
        }
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, parsed));
    }

    private boolean isAccessInfoVisible(BookingStatus status) {
        return status == BookingStatus.CONFIRMED
                || status == BookingStatus.CHECKED_IN
                || status == BookingStatus.CHECKED_OUT
                || status == BookingStatus.COMPLETED;
    }

    private boolean isWithinAccessInfoWindow(Booking booking) {
        if (booking == null || !isAccessInfoVisible(booking.getStatus())) {
            return false;
        }
        if (booking.getStatus() == BookingStatus.COMPLETED || booking.getCompletedAt() != null) {
            return false;
        }
        if (booking.getCheckedOutAt() != null
                && booking.getCheckedOutAt().plusHours(48).isBefore(nowBusiness())) {
            return false;
        }
        return true;
    }

    private ListingAccessInfoResponse fetchListingAccessInfo(Booking booking) {
        if (booking == null || booking.getListingId() == null || !isWithinAccessInfoWindow(booking)) {
            return null;
        }
        try {
            ApiResponse<ListingAccessInfoResponse> response = listingClient.getAccessInfoByListing(
                    serviceTokenProvider.bearerToken(),
                    booking.getListingId()
            );
            return response != null ? response.getData() : null;
        } catch (feign.FeignException.NotFound notFound) {
            log.debug("No listing access info configured for listing {}", booking.getListingId());
            return null;
        } catch (RuntimeException exception) {
            log.warn("Failed to fetch listing access info for listing {}: {}", booking.getListingId(), exception.getMessage());
            return null;
        }
    }

    private BookingDetailResponse.AccessInfo buildAccessInfo(
            ListingResponse listing,
            ListingAccessInfoResponse fetchedAccessInfo,
            boolean revealExactLocation
    ) {
        ListingAccessInfoResponse listingAccessInfo = fetchedAccessInfo != null
                ? fetchedAccessInfo
                : (revealExactLocation && listing != null ? listing.getAccessInfo() : null);
        if (listingAccessInfo != null) {
            List<BookingDetailResponse.GuideStep> guideSteps = listingAccessInfo.getCheckInGuide() != null
                    && !listingAccessInfo.getCheckInGuide().isEmpty()
                    ? listingAccessInfo.getCheckInGuide().stream()
                    .map(step -> BookingDetailResponse.GuideStep.builder()
                            .stepNumber(step.getStepNumber())
                            .title(step.getTitle())
                            .description(step.getDescription())
                            .imageUrl(step.getImageUrl())
                            .build())
                    .toList()
                    : buildCheckInGuide(listing, revealExactLocation);

            return BookingDetailResponse.AccessInfo.builder()
                    .wifiPassword(listingAccessInfo.getWifiPassword())
                    .entryCode(listingAccessInfo.getEntryCode())
                    .smartLockInstructions(listingAccessInfo.getSmartLockInstructions())
                    .keyPickupInstructions(listingAccessInfo.getKeyPickupInstructions())
                    .checkInGuide(guideSteps)
                    .build();
        }

        return BookingDetailResponse.AccessInfo.builder()
                .wifiPassword(null)
                .entryCode(null)
                .smartLockInstructions(null)
                .keyPickupInstructions(null)
                .checkInGuide(buildCheckInGuide(listing, revealExactLocation))
                .build();
    }

    private List<BookingDetailResponse.GuideStep> buildCheckInGuide(ListingResponse listing, boolean revealExactLocation) {
        if (listing == null) {
            return List.of();
        }

        return List.of(
                BookingDetailResponse.GuideStep.builder()
                        .stepNumber(1)
                        .title("Confirm your arrival window")
                        .description("Check in from " + formatTime(listing.getCheckInStartTime())
                                + (listing.getCheckInEndTime() != null ? " to " + formatTime(listing.getCheckInEndTime()) : "") + ".")
                        .imageUrl(resolveCoverImage(listing))
                        .build(),
                BookingDetailResponse.GuideStep.builder()
                        .stepNumber(2)
                        .title("Use the listing address")
                        .description(revealExactLocation ? buildFullAddress(listing) : buildApproximateAddress(listing))
                        .imageUrl(null)
                        .build()
        );
    }

    private String buildApproximateAddress(ListingResponse listing) {
        String approx = java.util.stream.Stream.of(
                        listing.getCity(),
                        listing.getState(),
                        listing.getCountry()
                )
                .filter(value -> value != null && !value.isBlank())
                .collect(java.util.stream.Collectors.joining(", "));
        return approx.isBlank() ? "Exact address will be shared after payment is confirmed." : approx;
    }

    /** Null unless the booking was paid and then cancelled. */
    private RefundOutboxService.RefundOverview fetchRefundOverview(Booking booking) {
        return isCancelledStatus(booking.getStatus()) && hasText(booking.getPaymentIntentId())
                ? refundOutboxService.getRefundOverview(booking.getBookingId())
                : null;
    }

    private BookingDetailResponse.PaymentSummary buildPaymentSummary(Booking booking) {
        RefundOutboxService.RefundOverview refund = fetchRefundOverview(booking);
        return BookingDetailResponse.PaymentSummary.builder()
                .totalAmount(BigDecimal.valueOf(booking.getTotalPrice()))
                .accommodationAmount(snapshotAmount(booking.getAccommodationSubtotal()))
                .cleaningFee(snapshotAmount(booking.getCleaningFee()))
                .serviceFee(snapshotAmount(booking.getServiceFee()))
                .taxes(snapshotAmount(booking.getTaxes()))
                .currency(booking.getCurrency())
                .refundPolicy(resolveRefundPolicy(booking))
                .providerTransactionReference(booking.getPaymentIntentId())
                .paymentStatus(resolvePaymentStatus(booking, refund))
                .refundStatus(refund != null ? refund.status() : null)
                .refundedAmount(refund != null ? refund.refundedAmount() : null)
                .refundRequestedAmount(refund != null ? refund.requestedAmount() : null)
                .build();
    }

    private PublicUserResponse fetchHostProfile(UUID hostId) {
        if (hostId == null) {
            return null;
        }

        try {
            return userClient.getPublicUser(hostId.toString());
        } catch (RuntimeException exception) {
            log.warn("Failed to fetch host profile for {}", hostId, exception);
            return null;
        }
    }

    private PublicUserResponse fetchGuestProfile(UUID guestId) {
        if (guestId == null) {
            return null;
        }

        try {
            return userClient.getPublicUser(guestId.toString());
        } catch (RuntimeException exception) {
            log.warn("Failed to fetch guest profile for {}", guestId, exception);
            return null;
        }
    }

    private List<Booking> findReservationsForListing(
            UUID listingId,
            UUID hostId,
            List<BookingStatus> statuses
    ) {
        // hostId null nghĩa là admin scope: query chỉ theo listing/status.
        // host scope phải thêm hostId để không lộ reservation của listing khác.
        boolean hasStatuses = statuses != null && !statuses.isEmpty();
        if (hostId == null) {
            return hasStatuses
                    ? bookingRepository.findByListingIdAndStatusInOrderByCheckInDateDescCreatedAtDesc(listingId, statuses)
                    : bookingRepository.findByListingIdOrderByCheckInDateDescCreatedAtDesc(listingId);
        }

        return hasStatuses
                ? bookingRepository.findByListingIdAndHostIdAndStatusInOrderByCheckInDateDescCreatedAtDesc(listingId, hostId, statuses)
                : bookingRepository.findByListingIdAndHostIdOrderByCheckInDateDescCreatedAtDesc(listingId, hostId);
    }

    private void ensureCanManageReservation(Jwt jwt, Booking booking) {
        // Quyền quản lý reservation: admin được phép toàn cục, host chỉ được phép với booking có hostId trùng subject JWT.
        if (isAdmin(jwt)) {
            return;
        }

        if (booking.getHostId() == null || !booking.getHostId().toString().equals(jwt.getSubject())) {
            throw BusinessException.forbidden("You cannot manage this reservation");
        }
    }

    private void validateReservationManagementStatus(BookingStatus status) {
        // CONFIRMED/EXPIRED thuộc payment/expiry flow, không cho host tự set từ dashboard.
        if (status == BookingStatus.CONFIRMED || status == BookingStatus.EXPIRED || isStayLifecycleStatus(status)) {
            throw BusinessException.badRequest("Reservation management cannot set system-owned status: " + status);
        }
    }

    private boolean isAdmin(Jwt jwt) {
        return ServiceRoles.isAdmin(jwt);
    }

    private boolean isTrustedPaymentClient(Jwt jwt) {
        // Realm role held only by the payment_service service account (was: azp string compare).
        return ServiceRoles.hasRealmRole(jwt, ServiceRoles.SERVICE_PAYMENT);
    }

    private boolean isBookingParticipant(Jwt jwt, Booking booking) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            return false;
        }
        try {
            UUID callerId = UUID.fromString(jwt.getSubject());
            return callerId.equals(booking.getGuestId()) || callerId.equals(booking.getHostId());
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String buildReservationCode(UUID bookingId) {
        // Mã ngắn phục vụ UI và trao đổi với guest/host; bookingId vẫn là khóa thật trong database.
        return "AIR-" + bookingId.toString().substring(0, 8).toUpperCase();
    }

    private String buildFullAddress(ListingResponse listing) {
        return java.util.stream.Stream.of(
                        listing.getAddress(),
                        listing.getCity(),
                        listing.getState(),
                        listing.getCountry(),
                        listing.getPostalCode()
                )
                .filter(value -> value != null && !value.isBlank())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private String formatTime(java.time.LocalTime time) {
        return time != null ? time.toString() : "the host's check-in time";
    }

    private String resolveRefundPolicy(Booking booking) {
        return booking.getStatus() == BookingStatus.PENDING_PAYMENT
                ? "Payment is still pending. Complete payment before the booking expires."
                : "Refund eligibility depends on the host cancellation policy and trip timing.";
    }

    private String resolvePaymentStatus(Booking booking, RefundOutboxService.RefundOverview refund) {
        if (booking.getPaymentIntentId() == null || booking.getPaymentIntentId().isBlank()) {
            return booking.getStatus() == BookingStatus.PENDING_PAYMENT ? "PAYMENT_PENDING" : null;
        }

        return switch (booking.getStatus()) {
            case CONFIRMED, CHECKED_IN, CHECKED_OUT, COMPLETED -> "PAID";
            case PENDING_PAYMENT -> "PAYMENT_PENDING";
            case EXPIRED -> "PAYMENT_CANCELLED";
            case CANCELLED_BY_GUEST, CANCELLED_BY_HOST, CANCELLED_BY_ADMIN -> resolveRefundPaymentStatus(booking, refund);
        };
    }

    private String resolveRefundPaymentStatus(Booking booking, RefundOutboxService.RefundOverview refund) {
        if (refund == null) {
            return "REFUND_PENDING";
        }
        return switch (refund.status()) {
            case "NONE" -> "NOT_REFUNDED";
            case "FAILED" -> "REFUND_FAILED";
            case "COMPLETED" -> refund.refundedAmount().compareTo(BigDecimal.valueOf(booking.getTotalPrice())) >= 0
                    ? "REFUNDED"
                    : "PARTIALLY_REFUNDED";
            default -> "REFUND_PENDING";
        };
    }

    /** ISO-8601 text for event payloads, null-safe. */
    static String isoText(LocalDateTime value) {
        return value == null
                ? null
                : java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(value.truncatedTo(ChronoUnit.SECONDS));
    }

    private String resolveTripLabel(Booking booking) {
        if (isCancelledStatus(booking.getStatus())) return "Cancelled trip";
        if (isPaidConfirmedStatus(booking.getStatus())) {
            LocalDateTime now = nowBusiness();
            if (now.isBefore(resolveScheduledCheckInAt(booking))) return "Upcoming trip";
            if (now.isBefore(resolveScheduledCheckOutAt(booking))) return "Ongoing trip";
            return "Past trip";
        }
        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT) return "Waiting for payment";
        return "Trip";
    }

    private String resolveCoverImage(ListingResponse listing) {
        if (listing == null || listing.getPhotos() == null || listing.getPhotos().isEmpty()) {
            return null;
        }
        return listing.getPhotos().stream()
                .filter(photo -> Boolean.TRUE.equals(photo.getIsCover()))
                .map(photo -> photo.getPhotoUrl())
                .findFirst()
                .orElseGet(() -> listing.getPhotos().getFirst().getPhotoUrl());
    }

    private void publishStatusTransitionEvent(BookingStatus previousStatus, Booking booking) {
        String eventType = switch (booking.getStatus()) {
            case CONFIRMED -> "BOOKING_CONFIRMED";
            case EXPIRED -> "BOOKING_EXPIRED";
            case CHECKED_IN -> "BOOKING_CHECKED_IN";
            case CHECKED_OUT -> "BOOKING_CHECKED_OUT";
            case COMPLETED -> "BOOKING_COMPLETED";
            case CANCELLED_BY_GUEST -> "BOOKING_CANCELLED_BY_GUEST";
            case CANCELLED_BY_HOST -> "BOOKING_CANCELLED_BY_HOST";
            case CANCELLED_BY_ADMIN -> "BOOKING_CANCELLED_BY_ADMIN";
            case PENDING_PAYMENT -> null;
        };

        if (eventType == null || previousStatus == booking.getStatus()) {
            return;
        }

        publishBookingEvent(
                eventType,
                booking,
                true,
                booking.getStatus() != BookingStatus.EXPIRED,
                booking.getStatus() == BookingStatus.CANCELLED_BY_ADMIN
        );
    }

    private void publishBookingEvent(
            String eventType,
            Booking booking,
            boolean guestRecipient,
            boolean hostRecipient,
            boolean adminRecipient
    ) {
        Map<String, Object> payload = bookingPayload(booking);
        if (guestRecipient) {
            notificationEventPublisher.publish(eventType, booking.getGuestId(), "GUEST", payload);
        }
        if (hostRecipient && booking.getHostId() != null) {
            notificationEventPublisher.publish(eventType, booking.getHostId(), "HOST", payload);
        }
        if (adminRecipient) {
            notificationEventPublisher.publishToRole(eventType, "ADMIN", payload);
        }
    }

    private void publishRefundCreated(Booking booking, BigDecimal amount, String businessCause, UUID businessCauseId) {
        notificationEventPublisher.publish(
                "REFUND_CREATED",
                booking.getGuestId(),
                "GUEST",
                Map.of(
                        "bookingId", booking.getBookingId().toString(),
                        "refundAmount", amount,
                        "currency", booking.getCurrency(),
                        "businessCause", businessCause,
                        "businessCauseId", businessCauseId.toString()
                )
        );
    }

    private void publishListingSuspendedNotification(
            UUID listingId,
            UUID hostId,
            String listingName,
            String content,
            LocalDateTime suspendedUntil
    ) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("userId", hostId != null ? hostId.toString() : "");
        payload.put("listingId", listingId.toString());
        payload.put("listingName", listingName != null && !listingName.isBlank()
                ? listingName
                : "Listing " + listingId);
        // ISO strings: the Kafka serializer writes a LocalDateTime as an array of numbers.
        payload.put("suspendedAt", isoText(nowBusiness()));
        payload.put("suspendedUntil", isoText(suspendedUntil));
        payload.put("content", content != null ? content : "");

        if (hostId != null) {
            notificationEventPublisher.publish("LISTING_SUSPENDED", hostId, "HOST", payload);
        }
        notificationEventPublisher.publishToRole("LISTING_SUSPENDED", "ADMIN", payload);
    }

    private Map<String, Object> bookingPayload(Booking booking) {
        return Map.of(
                "bookingId", booking.getBookingId().toString(),
                "listingId", booking.getListingId().toString(),
                "guestId", booking.getGuestId().toString(),
                "hostId", booking.getHostId() != null ? booking.getHostId().toString() : "",
                "status", booking.getStatus().name(),
                "checkInDate", booking.getCheckInDate().toString(),
                "checkOutDate", booking.getCheckOutDate().toString(),
                "totalAmount", booking.getTotalPrice(),
                "currency", booking.getCurrency()
        );
    }

    private Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return (Jwt) authentication.getPrincipal();
    }
}
