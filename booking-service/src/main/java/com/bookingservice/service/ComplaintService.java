package com.bookingservice.service;

import com.bookingservice.dto.request.AdminComplaintDecisionRequest;
import com.bookingservice.dto.request.AdminForceCancelRequest;
import com.bookingservice.dto.request.AdminListingStatusRequest;
import com.bookingservice.dto.request.CreateComplaintRequest;
import com.bookingservice.dto.request.HostComplaintResponseRequest;
import com.bookingservice.dto.request.ListingSuspensionRequest;
import com.bookingservice.dto.request.ListingUnsuspensionRequest;
import com.bookingservice.dto.response.ComplaintResponse;
import com.bookingservice.dto.response.BookingResponse;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.dto.response.ReservationDetailResponse;
import com.bookingservice.entity.AdminComplaintDecision;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingComplaint;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.entity.ComplaintStatus;
import com.bookingservice.entity.ComplaintType;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.security.ServiceTokenProvider;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Slf4j
public class ComplaintService {
    private static final int COMPLAINT_WINDOW_HOURS = 24;
    private static final int HOST_RESPONSE_DEADLINE_HOURS = 24;
    private static final int COMPLAINT_SCHEDULER_BATCH_SIZE = 100;
    private static final DateTimeFormatter NOTIFICATION_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private static final List<ComplaintStatus> ACTIVE_COMPLAINT_STATUSES = List.of(
            ComplaintStatus.WAITING_HOST_RESPONSE,
            ComplaintStatus.OPEN,
            ComplaintStatus.ESCALATED_TO_ADMIN,
            ComplaintStatus.RESOLVED,
            ComplaintStatus.REJECTED
    );

    private static final Map<ComplaintType, Collection<AdminComplaintDecision>> DECISION_MATRIX = Map.of(
            ComplaintType.CANNOT_CHECK_IN, List.of(
                    AdminComplaintDecision.FULL_REFUND,
                    AdminComplaintDecision.REJECT,
                    AdminComplaintDecision.SUSPEND_LISTING
            ),
            ComplaintType.NOT_AS_DESCRIBED, List.of(
                    AdminComplaintDecision.PARTIAL_REFUND,
                    AdminComplaintDecision.FULL_REFUND,
                    AdminComplaintDecision.REJECT,
                    AdminComplaintDecision.SUSPEND_LISTING
            ),
            ComplaintType.UNCLEAN, List.of(
                    AdminComplaintDecision.RESOLVE_NO_REFUND,
                    AdminComplaintDecision.PARTIAL_REFUND,
                    AdminComplaintDecision.REJECT
            ),
            ComplaintType.MISSING_AMENITY, List.of(
                    AdminComplaintDecision.RESOLVE_NO_REFUND,
                    AdminComplaintDecision.PARTIAL_REFUND,
                    AdminComplaintDecision.REJECT
            ),
            ComplaintType.SAFETY_ISSUE, List.of(
                    AdminComplaintDecision.FULL_REFUND,
                    AdminComplaintDecision.REJECT,
                    AdminComplaintDecision.SUSPEND_LISTING
            )
    );

    private final BookingComplaintRepository complaintRepository;
    private final BookingRepository bookingRepository;
    private final ListingClient listingClient;
    private final NotificationEventPublisher notificationEventPublisher;
    private final RefundOutboxService refundOutboxService;
    private final ServiceTokenProvider serviceTokenProvider;

    public ComplaintService(
            BookingComplaintRepository complaintRepository,
            BookingRepository bookingRepository,
            ListingClient listingClient,
            NotificationEventPublisher notificationEventPublisher,
            RefundOutboxService refundOutboxService
    ) {
        this(complaintRepository, bookingRepository, listingClient,
                notificationEventPublisher, refundOutboxService, null);
    }

    @Autowired
    public ComplaintService(
            BookingComplaintRepository complaintRepository,
            BookingRepository bookingRepository,
            ListingClient listingClient,
            NotificationEventPublisher notificationEventPublisher,
            RefundOutboxService refundOutboxService,
            ServiceTokenProvider serviceTokenProvider
    ) {
        this.complaintRepository = complaintRepository;
        this.bookingRepository = bookingRepository;
        this.listingClient = listingClient;
        this.notificationEventPublisher = notificationEventPublisher;
        this.refundOutboxService = refundOutboxService;
        this.serviceTokenProvider = serviceTokenProvider;
    }

    @Transactional
    public ComplaintResponse createComplaint(UUID bookingId, CreateComplaintRequest request) {
        Jwt jwt = currentJwt();
        UUID guestId = UUID.fromString(jwt.getSubject());
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (!booking.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Booking not found");
        }
        validateComplaintCreationEligibility(booking);
        if (complaintRepository.existsByBookingIdAndStatusIn(bookingId, ACTIVE_COMPLAINT_STATUSES)) {
            throw BusinessException.conflict("Booking already has an active complaint");
        }

        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        BookingComplaint complaint = complaintRepository.save(BookingComplaint.builder()
                .bookingId(booking.getBookingId())
                .guestId(booking.getGuestId())
                .hostId(booking.getHostId())
                .listingId(booking.getListingId())
                .type(request.getType())
                .status(ComplaintStatus.WAITING_HOST_RESPONSE)
                .description(request.getDescription().trim())
                .evidenceUrls(serializeEvidenceUrls(request.getEvidenceUrls()))
                .hostResponseDeadline(now.plusHours(HOST_RESPONSE_DEADLINE_HOURS))
                .build());
        publishComplaintEvent("COMPLAINT_CREATED", complaint, false, true, false);
        return mapToResponse(complaint);
    }

    @Transactional(readOnly = true)
    public List<ComplaintResponse> getMyComplaints() {
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        return complaintRepository.findByGuestIdOrderByCreatedAtDesc(guestId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ComplaintResponse> getHostComplaints() {
        UUID hostId = UUID.fromString(currentJwt().getSubject());
        return complaintRepository.findByHostIdOrderByCreatedAtDesc(hostId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<ComplaintResponse> getAdminComplaints(ComplaintStatus status, Pageable pageable) {
        requireAdmin(currentJwt());
        Page<BookingComplaint> complaints = status == null
                ? complaintRepository.findAllByOrderByCreatedAtDesc(pageable)
                : complaintRepository.findByStatusOrderByCreatedAtDesc(status, pageable);
        return complaints.map(this::mapToResponse);
    }

    @Transactional
    public ComplaintResponse respondAsHost(UUID complaintId, HostComplaintResponseRequest request) {
        Jwt jwt = currentJwt();
        UUID hostId = UUID.fromString(jwt.getSubject());
        BookingComplaint complaint = complaintRepository.findByIdForUpdate(complaintId)
                .orElseThrow(() -> BusinessException.notFound("Complaint not found"));
        if (!complaint.getHostId().equals(hostId) && !isAdmin(jwt)) {
            throw BusinessException.notFound("Complaint not found");
        }
        if (complaint.getStatus() != ComplaintStatus.WAITING_HOST_RESPONSE) {
            throw BusinessException.conflict("Complaint is not waiting for host response");
        }
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        complaint.setHostResponse(request.getResponse().trim());
        complaint.setHostRespondedAt(now);
        complaint.setStatus(ComplaintStatus.OPEN);
        complaint.setUpdatedAt(now);
        BookingComplaint saved = complaintRepository.save(complaint);
        publishComplaintEvent("COMPLAINT_RESPONDED", saved, true, false, false);
        return mapToResponse(saved);
    }

    @Transactional
    public ComplaintResponse acceptHostResponse(UUID complaintId) {
        BookingComplaint complaint = complaintRepository.findByIdForUpdate(complaintId)
                .orElseThrow(() -> BusinessException.notFound("Complaint not found"));
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        if (!complaint.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Complaint not found");
        }
        if (complaint.getStatus() != ComplaintStatus.OPEN) {
            throw BusinessException.conflict("Complaint is not open");
        }
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        complaint.setStatus(ComplaintStatus.RESOLVED);
        complaint.setResolvedAt(now);
        complaint.setUpdatedAt(now);
        BookingComplaint saved = complaintRepository.save(complaint);
        publishComplaintEvent("COMPLAINT_RESOLVED", saved, true, true, false);
        return mapToResponse(saved);
    }

    @Transactional
    public ComplaintResponse escalateToAdmin(UUID complaintId) {
        BookingComplaint complaint = complaintRepository.findByIdForUpdate(complaintId)
                .orElseThrow(() -> BusinessException.notFound("Complaint not found"));
        UUID guestId = UUID.fromString(currentJwt().getSubject());
        if (!complaint.getGuestId().equals(guestId)) {
            throw BusinessException.notFound("Complaint not found");
        }
        if (complaint.getStatus() != ComplaintStatus.OPEN) {
            throw BusinessException.conflict("Complaint cannot be escalated");
        }
        BookingComplaint saved = escalateComplaint(complaint);
        publishComplaintEvent("COMPLAINT_ESCALATED", saved, false, false, true);
        return mapToResponse(saved);
    }

    @Transactional
    public ComplaintResponse decideComplaint(UUID complaintId, AdminComplaintDecisionRequest request) {
        Jwt jwt = currentJwt();
        requireAdmin(jwt);
        BookingComplaint complaint = complaintRepository.findByIdForUpdate(complaintId)
                .orElseThrow(() -> BusinessException.notFound("Complaint not found"));
        Booking booking = bookingRepository.findByIdForUpdate(complaint.getBookingId())
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));

        if (complaint.getStatus() != ComplaintStatus.ESCALATED_TO_ADMIN) {
            throw BusinessException.conflict("Complaint is not escalated to admin");
        }
        if (!DECISION_MATRIX.getOrDefault(complaint.getType(), List.of()).contains(request.getDecision())) {
            throw BusinessException.conflict("Decision is not allowed for complaint type");
        }

        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        complaint.setAdminDecision(request.getDecision());
        complaint.setAdminNote(request.getAdminNote().trim());
        complaint.setUpdatedAt(now);

        switch (request.getDecision()) {
            case REJECT -> {
                complaint.setStatus(ComplaintStatus.REJECTED);
                complaint.setResolvedAt(now);
                publishComplaintEvent("COMPLAINT_REJECTED", complaint, true, true, false);
            }
            case RESOLVE_NO_REFUND -> {
                complaint.setStatus(ComplaintStatus.RESOLVED);
                complaint.setResolvedAt(now);
                publishComplaintEvent("COMPLAINT_RESOLVED", complaint, true, true, false);
            }
            case PARTIAL_REFUND -> {
                BigDecimal amount = request.getRefundAmount();
                if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0
                        || amount.compareTo(totalAmount(booking)) >= 0) {
                    throw BusinessException.badRequest("Partial refund must be greater than zero and less than total amount");
                }
                if (!com.bookingservice.constant.CurrencyAmounts.isWholeUnits(amount, booking.getCurrency())) {
                    // B1: payment-service transfers whole currency units only (VND has no decimals).
                    throw BusinessException.badRequest("Refund amount has more decimals than " + booking.getCurrency() + " allows");
                }
                assertRefundWithinRemainingTotal(booking, amount);
                complaint.setRefundAmount(money(amount));
                createRefund(jwt, booking, money(amount), "COMPLAINT_PARTIAL_REFUND", "Complaint decision " + complaintId,
                        "COMPLAINT_DECISION", complaintId);
                publishRefundCreated(booking, money(amount), "COMPLAINT_DECISION", complaintId);
                complaint.setStatus(ComplaintStatus.RESOLVED);
                complaint.setResolvedAt(now);
                publishComplaintEvent("COMPLAINT_RESOLVED", complaint, true, true, false);
            }
            case FULL_REFUND -> {
                BigDecimal amount = remainingRefundableAmount(booking);
                if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                    throw BusinessException.conflict("Booking has already been fully refunded or queued for full refund");
                }
                complaint.setRefundAmount(amount);
                refundOutboxService.enqueue(booking.getBookingId(), amount, remainingPlatformFee(booking),
                        "COMPLAINT_FULL_REFUND", "Complaint decision " + complaintId, "COMPLAINT_DECISION", complaintId);
                publishRefundCreated(booking, amount, "COMPLAINT_DECISION", complaintId);
                if (booking.getStatus() == BookingStatus.CHECKED_IN || isCheckedInForComplaint(booking, now)) {
                    booking.setStatus(BookingStatus.CANCELLED_BY_ADMIN);
                    booking.setCancelledAt(now);
                    booking.setCancellationReason("Admin complaint full refund: " + request.getAdminNote().trim());
                    bookingRepository.save(booking);
                    publishBookingCancelledByAdmin(booking);
                }
                complaint.setStatus(ComplaintStatus.RESOLVED);
                complaint.setResolvedAt(now);
                publishComplaintEvent("COMPLAINT_RESOLVED", complaint, true, true, false);
            }
            case SUSPEND_LISTING -> {
                listingClient.suspendListing(serviceBearerOrAdmin(jwt), complaint.getListingId(),
                        ListingSuspensionRequest.builder()
                                .suspendedUntil(now.plusDays(7))
                                .reason("Admin complaint decision: " + request.getAdminNote().trim())
                                .build());
                publishListingSuspendedNotification(
                        complaint.getListingId(),
                        complaint.getHostId() != null ? complaint.getHostId().toString() : null,
                        null,
                        "Admin complaint decision: " + request.getAdminNote().trim(),
                        now.plusDays(7)
                );
                complaint.setStatus(ComplaintStatus.RESOLVED);
                complaint.setResolvedAt(now);
                publishComplaintEvent("COMPLAINT_RESOLVED", complaint, true, true, false);
            }
        }

        return mapToResponse(complaintRepository.save(complaint));
    }

    @Transactional
    public ReservationDetailResponse forceCancelBooking(UUID bookingId, @Valid AdminForceCancelRequest request) {
        Jwt jwt = currentJwt();
        requireAdmin(jwt);
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Booking not found"));
        if (booking.getStatus() != BookingStatus.CONFIRMED && booking.getStatus() != BookingStatus.CHECKED_IN) {
            throw BusinessException.conflict("Admin can force cancel only confirmed or checked-in bookings");
        }

        BigDecimal refundAmount = request.getRefundAmount();
        if (refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) > 0) {
            if (refundAmount.compareTo(totalAmount(booking)) > 0) {
                throw BusinessException.badRequest("Refund amount cannot exceed total booking amount");
            }
            if (!com.bookingservice.constant.CurrencyAmounts.isWholeUnits(refundAmount, booking.getCurrency())) {
                throw BusinessException.badRequest("Refund amount has more decimals than " + booking.getCurrency() + " allows");
            }
            assertRefundWithinRemainingTotal(booking, refundAmount);
        }

        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        booking.setStatus(BookingStatus.CANCELLED_BY_ADMIN);
        booking.setCancelledAt(now);
        booking.setCancellationReason(request.getReason() + " - " + request.getAdminNote());
        Booking saved = bookingRepository.save(booking);
        publishBookingCancelledByAdmin(saved);

        if (refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) > 0) {
            // The platform fee goes back to the guest only when nothing of the payment is kept.
            boolean fullRefund = refundAmount.compareTo(remainingRefundableAmount(saved)) == 0;
            refundOutboxService.enqueue(saved.getBookingId(), money(refundAmount),
                    fullRefund ? remainingPlatformFee(saved) : BigDecimal.ZERO, "ADMIN_FORCE_CANCELLATION",
                    "Admin force cancellation: " + request.getAdminNote(), "ADMIN_FORCE_CANCELLATION", saved.getBookingId());
            publishRefundCreated(saved, money(refundAmount), "ADMIN_FORCE_CANCELLATION", saved.getBookingId());
        }

        return ReservationDetailResponse.builder()
                .reservationId(saved.getBookingId())
                .reservationCode("AIR-" + saved.getBookingId().toString().substring(0, 8).toUpperCase())
                .listingId(saved.getListingId())
                .hostId(saved.getHostId())
                .guestId(saved.getGuestId())
                .checkInDate(saved.getCheckInDate())
                .checkOutDate(saved.getCheckOutDate())
                .totalNights(saved.getTotalNights())
                .status(saved.getStatus())
                .statusDisplayName(BookingResponse.getStatusDisplayName(saved.getStatus()))
                .currency(saved.getCurrency())
                .totalAmount(saved.getTotalPrice())
                .paymentIntentId(saved.getPaymentIntentId())
                .createdAt(saved.getCreatedAt())
                .expiresAt(saved.getExpiresAt())
                .paidAt(saved.getPaidAt())
                .checkedInAt(saved.getCheckedInAt())
                .checkedOutAt(saved.getCheckedOutAt())
                .completedAt(saved.getCompletedAt())
                .cancelledAt(saved.getCancelledAt())
                .cancellationReason(saved.getCancellationReason())
                .numAdults(saved.getNumAdults())
                .numChildren(saved.getNumChildren())
                .numInfants(saved.getNumInfants())
                .numPets(saved.getNumPets())
                .guestNotes(saved.getGuestNotes())
                .build();
    }

    public void suspendListing(UUID listingId, AdminListingStatusRequest request) {
        Jwt jwt = currentJwt();
        requireAdmin(jwt);
        ListingNotificationContext listingContext =
                resolveListingNotificationContext("Bearer " + jwt.getTokenValue(), listingId);
        // Use SERVICE_BOOKING token so listing-service's ListingNotificationPublisher does not duplicate
        // the LISTING_SUSPENDED event that booking-service publishes below.
        listingClient.suspendListing(serviceBearerOrAdmin(jwt), listingId,
                ListingSuspensionRequest.builder()
                        .suspendedUntil(request.getSuspendedUntil())
                        .reason(request.getReason())
                        .overrideExisting(true)
                        .build());
        publishListingSuspendedNotification(
                listingId,
                listingContext.hostId(),
                listingContext.listingName(),
                request.getReason(),
                request.getSuspendedUntil()
        );
    }

    public void unsuspendListing(UUID listingId, AdminListingStatusRequest request) {
        Jwt jwt = currentJwt();
        requireAdmin(jwt);
        ListingNotificationContext listingContext =
                resolveListingNotificationContext("Bearer " + jwt.getTokenValue(), listingId);
        listingClient.unsuspendListing(serviceBearerOrAdmin(jwt), listingId,
                ListingUnsuspensionRequest.builder()
                        .reason(request.getReason())
                        .build());
        publishListingNotification(
                "LISTING_UNSUSPENDED",
                listingId,
                listingContext.hostId(),
                listingContext.listingName(),
                request.getReason(),
                null
        );
    }

    private String serviceBearerOrAdmin(Jwt jwt) {
        if (serviceTokenProvider != null) {
            try {
                String token = serviceTokenProvider.bearerToken();
                if (token != null && !token.isBlank()) {
                    return token;
                }
            } catch (RuntimeException ex) {
                log.warn("Could not obtain SERVICE_BOOKING token; falling back to admin JWT: {}", ex.getMessage());
            }
        }
        return "Bearer " + jwt.getTokenValue();
    }

    private BigDecimal remainingRefundableAmount(Booking booking) {
        BigDecimal total = totalAmount(booking);
        BigDecimal alreadyQueued = refundOutboxService.sumActiveRefundAmountByBookingId(booking.getBookingId());
        if (alreadyQueued == null) {
            alreadyQueued = BigDecimal.ZERO;
        }
        return money(total.subtract(alreadyQueued).max(BigDecimal.ZERO));
    }

    private BigDecimal remainingPlatformFee(Booking booking) {
        BigDecimal alreadyReturned = refundOutboxService.sumActivePlatformFeeRefundByBookingId(booking.getBookingId());
        BigDecimal fee = BigDecimal.valueOf(BookingService.computePlatformFeeAmount(booking));
        return money(alreadyReturned == null ? fee : fee.subtract(alreadyReturned).max(BigDecimal.ZERO));
    }

    private void assertRefundWithinRemainingTotal(Booking booking, BigDecimal requested) {
        BigDecimal remaining = remainingRefundableAmount(booking);
        if (requested.compareTo(remaining) > 0) {
            throw BusinessException.conflict(
                    "Requested refund exceeds remaining refundable booking amount (" + remaining + ")");
        }
    }

    @Scheduled(fixedDelayString = "${booking.complaints.auto-escalate-delay-ms:60000}")
    @Transactional
    public void autoEscalateOverdueComplaints() {
        List<BookingComplaint> overdue = complaintRepository
                .findByStatusAndHostResponseDeadlineBeforeOrderByHostResponseDeadlineAsc(
                ComplaintStatus.WAITING_HOST_RESPONSE,
                LocalDateTime.now(BookingService.BUSINESS_ZONE),
                PageRequest.of(0, COMPLAINT_SCHEDULER_BATCH_SIZE)
        );
        overdue.forEach(complaint -> {
            BookingComplaint escalated = escalateComplaint(complaint);
            publishComplaintEvent("COMPLAINT_ESCALATED", escalated, false, false, true);
        });
    }

    @Scheduled(fixedDelayString = "${booking.complaints.auto-close-delay-ms:300000}")
    @Transactional
    public void autoCloseFinalizedComplaints() {
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        LocalDateTime closeBefore = now.minusHours(24);
        List<BookingComplaint> finalized = complaintRepository
                .findByStatusInAndResolvedAtBeforeOrderByResolvedAtAsc(
                List.of(ComplaintStatus.RESOLVED, ComplaintStatus.REJECTED),
                closeBefore,
                PageRequest.of(0, COMPLAINT_SCHEDULER_BATCH_SIZE)
        );
        finalized.forEach(complaint -> {
            complaint.setStatus(ComplaintStatus.CLOSED);
            complaint.setClosedAt(now);
            complaint.setUpdatedAt(now);
            complaintRepository.save(complaint);
        });
    }

    private void validateComplaintCreationEligibility(Booking booking) {
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        if (!isCheckedInForComplaint(booking, now)) {
            throw BusinessException.conflict("Complaint can be created only for checked-in bookings");
        }
        LocalDateTime effectiveCheckedInAt = resolveEffectiveCheckedInAt(booking);
        if (effectiveCheckedInAt == null
                || effectiveCheckedInAt.plusHours(COMPLAINT_WINDOW_HOURS).isBefore(now)) {
            throw BusinessException.conflict("Complaint window has expired");
        }
    }

    private boolean isCheckedInForComplaint(Booking booking, LocalDateTime now) {
        if (booking.getStatus() == BookingStatus.CHECKED_IN) {
            return true;
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED || booking.getPaidAt() == null) {
            return false;
        }
        LocalDateTime scheduledCheckInAt = resolveScheduledCheckInAt(booking);
        LocalDateTime scheduledCheckOutAt = resolveScheduledCheckOutAt(booking);
        return scheduledCheckInAt != null
                && scheduledCheckOutAt != null
                && !now.isBefore(scheduledCheckInAt)
                && now.isBefore(scheduledCheckOutAt);
    }

    private LocalDateTime resolveEffectiveCheckedInAt(Booking booking) {
        if (booking.getCheckedInAt() != null) {
            return booking.getCheckedInAt();
        }
        return resolveScheduledCheckInAt(booking);
    }

    private LocalDateTime resolveScheduledCheckInAt(Booking booking) {
        if (booking.getScheduledCheckInAt() != null) {
            return booking.getScheduledCheckInAt();
        }
        return booking.getCheckInDate() != null
                ? booking.getCheckInDate().atTime(15, 0)
                : null;
    }

    private LocalDateTime resolveScheduledCheckOutAt(Booking booking) {
        if (booking.getScheduledCheckOutAt() != null) {
            return booking.getScheduledCheckOutAt();
        }
        return booking.getCheckOutDate() != null
                ? booking.getCheckOutDate().atTime(11, 0)
                : null;
    }

    private BookingComplaint escalateComplaint(BookingComplaint complaint) {
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        complaint.setStatus(ComplaintStatus.ESCALATED_TO_ADMIN);
        complaint.setEscalatedAt(now);
        complaint.setUpdatedAt(now);
        return complaintRepository.save(complaint);
    }

    private void createRefund(
            Jwt jwt,
            Booking booking,
            BigDecimal amount,
            String reason,
            String details,
            String businessCause,
            UUID businessCauseId
    ) {
        // A1: recorded in the decision transaction, sent to payment-service after commit.
        refundOutboxService.enqueue(booking.getBookingId(), amount, reason, details, businessCause, businessCauseId);
    }

    private BigDecimal totalAmount(Booking booking) {
        return money(BigDecimal.valueOf(booking.getTotalPrice()));
    }

    private BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    private String serializeEvidenceUrls(List<String> evidenceUrls) {
        if (evidenceUrls == null || evidenceUrls.isEmpty()) {
            return null;
        }
        return evidenceUrls.stream()
                .filter(url -> url != null && !url.isBlank())
                .map(String::trim)
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    private List<String> deserializeEvidenceUrls(String evidenceUrls) {
        if (evidenceUrls == null || evidenceUrls.isBlank()) {
            return List.of();
        }
        return evidenceUrls.lines().toList();
    }

    private ComplaintResponse mapToResponse(BookingComplaint complaint) {
        return ComplaintResponse.builder()
                .complaintId(complaint.getComplaintId())
                .bookingId(complaint.getBookingId())
                .guestId(complaint.getGuestId())
                .hostId(complaint.getHostId())
                .listingId(complaint.getListingId())
                .type(complaint.getType())
                .status(complaint.getStatus())
                .description(complaint.getDescription())
                .evidenceUrls(deserializeEvidenceUrls(complaint.getEvidenceUrls()))
                .hostResponse(complaint.getHostResponse())
                .hostRespondedAt(complaint.getHostRespondedAt())
                .hostResponseDeadline(complaint.getHostResponseDeadline())
                .escalatedAt(complaint.getEscalatedAt())
                .adminNote(complaint.getAdminNote())
                .adminDecision(complaint.getAdminDecision())
                .refundAmount(complaint.getRefundAmount())
                .resolvedAt(complaint.getResolvedAt())
                .closedAt(complaint.getClosedAt())
                .createdAt(complaint.getCreatedAt())
                .updatedAt(complaint.getUpdatedAt())
                .build();
    }

    private void publishComplaintEvent(
            String eventType,
            BookingComplaint complaint,
            boolean guestRecipient,
            boolean hostRecipient,
            boolean adminRecipient
    ) {
        Map<String, Object> payload = Map.of(
                "complaintId", complaint.getComplaintId().toString(),
                "bookingId", complaint.getBookingId().toString(),
                "listingId", complaint.getListingId().toString(),
                "type", complaint.getType().name(),
                "status", complaint.getStatus().name()
        );
        if (guestRecipient) {
            notificationEventPublisher.publish(eventType, complaint.getGuestId(), "GUEST", payload);
        }
        if (hostRecipient) {
            notificationEventPublisher.publish(eventType, complaint.getHostId(), "HOST", payload);
        }
        if (adminRecipient) {
            notificationEventPublisher.publishToRole(eventType, "ADMIN", payload);
        }
    }

    private void publishBookingCancelledByAdmin(Booking booking) {
        Map<String, Object> payload = bookingPayload(booking);
        notificationEventPublisher.publish("BOOKING_CANCELLED_BY_ADMIN", booking.getGuestId(), "GUEST", payload);
        if (booking.getHostId() != null) {
            notificationEventPublisher.publish("BOOKING_CANCELLED_BY_ADMIN", booking.getHostId(), "HOST", payload);
        }
        notificationEventPublisher.publishToRole("BOOKING_CANCELLED_BY_ADMIN", "ADMIN", payload);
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
            String hostId,
            String listingName,
            String reason,
            LocalDateTime suspendedUntil
    ) {
        publishListingNotification("LISTING_SUSPENDED", listingId, hostId, listingName, reason, suspendedUntil);
    }

    private void publishListingNotification(
            String eventType,
            UUID listingId,
            String hostId,
            String listingName,
            String content,
            LocalDateTime suspendedUntil
    ) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("userId", hostId != null ? hostId : "");
        payload.put("listingId", listingId.toString());
        payload.put("listingName", listingName != null && !listingName.isBlank()
                ? listingName
                : "Listing " + listingId);
        // ISO strings: the Kafka serializer writes a LocalDateTime as an array of numbers.
        payload.put("suspendedAt", BookingService.isoText(LocalDateTime.now(BookingService.BUSINESS_ZONE)));
        payload.put("suspendedUntil", BookingService.isoText(suspendedUntil));
        payload.put("content", content != null ? content : "");

        String resolvedListingName = listingName != null && !listingName.isBlank()
                ? listingName
                : "Listing " + listingId;
        String explicitTitle = "LISTING_SUSPENDED".equals(eventType)
                ? "Admin suspended: " + resolvedListingName
                : "Admin restored: " + resolvedListingName;
        String explicitMessage = "LISTING_SUSPENDED".equals(eventType)
                ? (suspendedUntil != null ? " until " + NOTIFICATION_TIME.format(suspendedUntil) : "")
                        + (content != null && !content.isBlank() ? ". Reason: " + content : ".")
                : (content != null && !content.isBlank() ? ". Note: " + content : ".");

        if (hostId != null) {
            notificationEventPublisher.publish(
                    eventType,
                    hostId,
                    "HOST",
                    explicitTitle,
                    explicitMessage,
                    Map.of("href", "/host/listings"),
                    payload
            );
        }
        notificationEventPublisher.publishToRole(eventType, "ADMIN", payload);
    }

    private ListingNotificationContext resolveListingNotificationContext(String bearerToken, UUID listingId) {
        try {
            var response = listingClient.getListingById(bearerToken, listingId);
            ListingResponse listing = response != null ? response.getData() : null;
            if (listing == null) {
                return new ListingNotificationContext(null, null);
            }
            String hostId = listing.getHostId() != null ? listing.getHostId().trim() : null;
            return new ListingNotificationContext(hostId, listing.getTitle());
        } catch (RuntimeException ex) {
            log.warn("Failed to resolve host for listing notification listingId={}", listingId, ex);
            return new ListingNotificationContext(null, null);
        }
    }

    private record ListingNotificationContext(String hostId, String listingName) {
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

    private void requireAdmin(Jwt jwt) {
        if (!isAdmin(jwt)) {
            throw BusinessException.forbidden("Admin role is required");
        }
    }

    private boolean isAdmin(Jwt jwt) {
        return com.bookingservice.security.ServiceRoles.isAdmin(jwt);
    }
}
