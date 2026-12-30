package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.notificationservice.dto.NotificationResponse;
import com.notificationservice.model.NotificationDocument;
import com.notificationservice.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {
    private static final String RETIRED_MESSAGE_TYPE = "MESSAGE";
    private static final DateTimeFormatter DISPLAY_DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final Set<String> SAFE_META_KEYS = Set.of(
            "bookingId",
            "listingId",
            "complaintId",
            "penaltyId",
            "refundId",
            "payoutId",
            "ratingId",
            "status",
            "checkInDate",
            "checkOutDate",
            "listingName",
            "suspendedUntil",
            "points",
            "complaintType",
            "refundAmount",
            "hostEarnings",
            "currency",
            "businessCause",
            "businessCauseId"
    );

    private final NotificationRepository notificationRepository;
    private final MongoTemplate mongoTemplate;

    @Transactional
    public NotificationDocument saveEvent(NotificationEvent event) {
        Map<String, Object> payload = event.getPayload() == null ? Map.of() : event.getPayload();
        Map<String, Object> meta = mergeMeta(event.getEventType(), event.getMeta(), payload, event.getRecipientRole());
        String normalizedEventId = event.getEventId() != null && !event.getEventId().isBlank()
                ? event.getEventId().trim()
                : null;
        NotificationDocument document = NotificationDocument.builder()
                .eventId(normalizedEventId)
                .userId(event.getRecipientId())
                .type(event.getEventType())
                .title(resolveTitle(event.getEventType(), event.getTitle(), payload))
                .message(resolveMessage(event.getEventType(), event.getMessage(), payload))
                .meta(meta)
                .read(false)
                .createdAt(event.getOccurredAt() == null ? Instant.now() : event.getOccurredAt())
                .updatedAt(Instant.now())
                .build();

        try {
            return notificationRepository.save(document);
        } catch (DuplicateKeyException duplicate) {
            log.info("Skipping duplicate notification eventId={} userId={} type={}",
                    normalizedEventId, event.getRecipientId(), event.getEventType());
            return null;
        }
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(String userId) {
        return notificationRepository.countByUserIdAndReadFalseAndTypeNot(
                userId,
                RETIRED_MESSAGE_TYPE
        );
    }

    @Transactional(readOnly = true)
    public List<NotificationResponse> getNotifications(String userId, boolean unreadOnly, int limit) {
        return getNotifications(userId, unreadOnly, 0, limit);
    }

    @Transactional(readOnly = true)
    public List<NotificationResponse> getNotifications(String userId, boolean unreadOnly, int page, int limit) {
        int safePage = Math.max(0, page);
        int safeLimit = Math.max(1, Math.min(limit, 100));
        var pageable = PageRequest.of(safePage, safeLimit, Sort.by(Sort.Direction.DESC, "createdAt"));
        var resultPage = unreadOnly
                ? notificationRepository.findByUserIdAndReadFalseAndTypeNotOrderByCreatedAtDesc(
                        userId,
                        RETIRED_MESSAGE_TYPE,
                        pageable
                )
                : notificationRepository.findByUserIdAndTypeNotOrderByCreatedAtDesc(
                        userId,
                        RETIRED_MESSAGE_TYPE,
                        pageable
                );

        return resultPage.getContent().stream().map(this::toResponse).toList();
    }

    @Transactional
    public void markAllAsRead(String userId) {
        Query query = Query.query(Criteria.where("userId").is(userId)
                .and("read").is(false)
                .and("type").ne(RETIRED_MESSAGE_TYPE));
        Update update = new Update()
                .set("read", true)
                .set("updatedAt", Instant.now());
        mongoTemplate.updateMulti(query, update, NotificationDocument.class);
    }

    @Transactional
    public void markAsRead(String userId, String notificationId) {
        NotificationDocument notification = notificationRepository
                .findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        notification.setRead(true);
        notification.setUpdatedAt(Instant.now());
        notificationRepository.save(notification);
    }

    @Transactional
    public void deleteNotification(String userId, String notificationId) {
        NotificationDocument notification = notificationRepository
                .findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        notificationRepository.delete(notification);
    }

    public NotificationResponse toResponse(NotificationDocument document) {
        return NotificationResponse.builder()
                .id(document.getId())
                .type(document.getType())
                .title(document.getTitle())
                .message(document.getMessage())
                .meta(document.getMeta())
                .read(Boolean.TRUE.equals(document.getRead()))
                .createdAt(document.getCreatedAt())
                .build();
    }

    private Map<String, Object> mergeMeta(
            String eventType,
            Map<String, Object> meta,
            Map<String, Object> payload,
            String recipientRole
    ) {
        Map<String, Object> merged = new LinkedHashMap<>();
        copySafeMeta(payload, merged);
        copySafeMeta(meta, merged);
        String href = resolveHref(eventType, merged, recipientRole);
        if (href != null && !href.isBlank()) {
            merged.put("href", href);
        } else {
            merged.remove("href");
        }
        return merged;
    }

    private void copySafeMeta(Map<String, Object> source, Map<String, Object> target) {
        if (source == null || source.isEmpty()) {
            return;
        }
        SAFE_META_KEYS.forEach(key -> {
            Object value = source.get(key);
            if (value instanceof Number || value instanceof Boolean) {
                target.put(key, value);
            } else if (value instanceof CharSequence) {
                String normalized = value.toString().trim();
                if (!normalized.isEmpty() && normalized.length() <= 500) {
                    target.put(key, normalized);
                }
            }
        });
        LocalDateTime suspendedUntil = parseDateTime(source.get("suspendedUntil"));
        if (suspendedUntil != null) {
            target.put("suspendedUntil", suspendedUntil.toString());
        }
    }

    private String resolveTitle(String eventType, String explicitTitle, Map<String, Object> payload) {
        if (explicitTitle != null && !explicitTitle.isBlank()) {
            return explicitTitle;
        }

        String listingName = listingName(payload);

        return switch (eventType == null ? "" : eventType) {
            case "BOOKING_REQUEST_CREATED" -> "Booking request created";
            case "BOOKING_CONFIRMED" -> "Booking confirmed";
            case "BOOKING_EXPIRED" -> "Booking expired";
            case "BOOKING_CHECKED_IN" -> "Guest checked in";
            case "BOOKING_CHECKED_OUT" -> "Guest checked out";
            case "BOOKING_COMPLETED" -> "Booking completed";
            case "BOOKING_CANCELLED_BY_GUEST" -> "Guest cancelled booking";
            case "BOOKING_CANCELLED_BY_HOST" -> "Host cancelled booking";
            case "BOOKING_CANCELLED_BY_ADMIN" -> "Booking cancelled by admin";
            case "REFUND_CREATED" -> "Refund created";
            case "REFUND_COMPLETED" -> "Refund completed";
            case "REFUND_FAILED" -> "Refund requires attention";
            case "PAYOUT_COMPLETED" -> "Host payout settled";
            case "COMPLAINT_CREATED" -> "New guest complaint";
            case "COMPLAINT_RESPONDED" -> "Host responded to complaint";
            case "COMPLAINT_ESCALATED" -> "Complaint escalated to admin";
            case "COMPLAINT_RESOLVED" -> "Complaint resolved";
            case "COMPLAINT_REJECTED" -> "Complaint rejected";
            case "HOST_PENALTY_CREATED" -> "Host cancellation penalty applied";
            case "HOST_PENALTY_WAIVED" -> "Host cancellation penalty waived";
            case "REVIEW_CREATED" -> "New guest review";
            case "LISTING_SUSPENDED" ->
                    "Admin suspended: " + listingName;
            case "LISTING_UNSUSPENDED" ->
                    "Admin restored: " + listingName;
            default -> "Notification";
        };
    }

    private String resolveMessage(String eventType, String explicitMessage, Map<String, Object> payload) {
        if (explicitMessage != null && !explicitMessage.isBlank()) {
            return explicitMessage;
        }

        String bookingId = stringValue(payload.get("bookingId"));
        String listingId = stringValue(payload.get("listingId"));
        String listingName = listingName(payload);
        String currency = stringValue(payload.get("currency"));
        String refundAmount = moneyValue(payload.get("refundAmount"));
        String hostEarnings = moneyValue(payload.get("hostEarnings"));
        String points = stringValue(payload.get("points"));
        String suspendedUntil = dateTimeValue(payload.get("suspendedUntil"));

        return switch (eventType == null ? "" : eventType) {
            case "BOOKING_REQUEST_CREATED" ->
                    "A booking request was created for listing " + shortRef(listingId) + ".";
            case "BOOKING_CONFIRMED" ->
                    "Your booking " + shortRef(bookingId) + " has been confirmed.";
            case "BOOKING_EXPIRED" ->
                    "A booking request has expired.";
            case "BOOKING_CHECKED_IN" ->
                    "Check-in has been recorded for " + shortRef(bookingId) + ".";
            case "BOOKING_CHECKED_OUT" ->
                    "Check-out has been recorded for " + shortRef(bookingId) + ".";
            case "BOOKING_COMPLETED" ->
                    "Your stay has been completed.";
            case "BOOKING_CANCELLED_BY_GUEST" ->
                    "A guest cancelled booking " + shortRef(bookingId) + ".";
            case "BOOKING_CANCELLED_BY_HOST" ->
                    "A host cancelled booking " + shortRef(bookingId) + ".";
            case "BOOKING_CANCELLED_BY_ADMIN" ->
                    "A booking was cancelled by admin.";
            case "REFUND_CREATED" ->
                    "Refund " + (refundAmount != null ? refundAmount : "") + suffixCurrency(currency) + " was created.";
            case "REFUND_COMPLETED" ->
                    "Your refund of " + (refundAmount != null ? refundAmount : "") + suffixCurrency(currency)
                            + " for booking " + shortRef(bookingId) + " has been completed.";
            case "REFUND_FAILED" ->
                    "Refund for booking " + shortRef(bookingId) + " failed and requires admin follow-up.";
            case "PAYOUT_COMPLETED" ->
                    "Your payout" + (hostEarnings != null ? " of " + hostEarnings + suffixCurrency(currency) : "")
                            + " for booking " + shortRef(bookingId) + " has been settled.";
            case "COMPLAINT_CREATED" ->
                    "A guest filed a complaint for booking " + shortRef(bookingId) + ". Please respond within 24 hours.";
            case "COMPLAINT_RESPONDED" ->
                    "The host responded to your complaint for booking " + shortRef(bookingId) + ".";
            case "COMPLAINT_ESCALATED" ->
                    "Complaint for booking " + shortRef(bookingId) + " has been escalated for admin review.";
            case "COMPLAINT_RESOLVED" ->
                    "The complaint for booking " + shortRef(bookingId) + " has been resolved.";
            case "COMPLAINT_REJECTED" ->
                    "The complaint for booking " + shortRef(bookingId) + " was reviewed and rejected.";
            case "HOST_PENALTY_CREATED" ->
                    "A cancellation penalty (" + (points != null ? points : "1") + " pts) was recorded for booking "
                            + shortRef(bookingId) + ".";
            case "HOST_PENALTY_WAIVED" ->
                    "Your host penalty for booking " + shortRef(bookingId) + " has been waived by admin.";
            case "REVIEW_CREATED" ->
                    "A guest posted a new review for listing \"" + listingName + "\".";
            case "LISTING_SUSPENDED" ->
                    "Admin suspended \"" + listingName + "\""
                            + (suspendedUntil != null
                            ? " until " + suspendedUntil
                            : "")
                            + (stringValue(payload.get("content")) != null
                            && !stringValue(payload.get("content")).isBlank()
                            ? ". Reason: " + stringValue(payload.get("content"))
                            : ".");
            case "LISTING_UNSUSPENDED" ->
                    "Admin restored \"" + listingName + "\""
                            + (stringValue(payload.get("content")) != null
                            && !stringValue(payload.get("content")).isBlank()
                            ? ". Note: " + stringValue(payload.get("content"))
                            : ".");
            default -> {
                if (bookingId != null || listingId != null) {
                    yield "Booking " + shortRef(bookingId) + " / listing " + shortRef(listingId) + " was updated.";
                }
                yield "You have a new notification.";
            }
        };
    }

    private String resolveHref(String eventType, Map<String, Object> data, String recipientRole) {
        String bookingId = stringValue(data.get("bookingId"));
        String listingId = stringValue(data.get("listingId"));
        String role = recipientRole == null ? "" : recipientRole.toUpperCase(Locale.ROOT);

        if (eventType == null) {
            return null;
        }

        if (eventType.startsWith("BOOKING_") && bookingId != null && !bookingId.isBlank()) {
            return switch (role) {
                case "HOST" -> "/host/reservations/" + bookingId;
                case "ADMIN" -> "/admin/reservations";
                default -> "/trips/" + bookingId;
            };
        }

        if ("LISTING_SUSPENDED".equals(eventType) || "LISTING_UNSUSPENDED".equals(eventType)) {
            return "ADMIN".equals(role) ? "/admin/listings" : "/host/listings";
        }

        if ("REFUND_CREATED".equals(eventType) || "REFUND_COMPLETED".equals(eventType) || "REFUND_FAILED".equals(eventType)) {
            if ("ADMIN".equals(role)) {
                return "/admin/refunds";
            }
            return bookingId != null && !bookingId.isBlank() ? "/trips/" + bookingId : "/trips";
        }

        if ("PAYOUT_COMPLETED".equals(eventType)) {
            return "ADMIN".equals(role) ? "/admin/transactions" : "/host/transactions";
        }

        if (eventType.startsWith("COMPLAINT_")) {
            return switch (role) {
                case "ADMIN" -> "/admin/complaints";
                case "HOST" -> bookingId != null && !bookingId.isBlank()
                        ? "/host/reservations/" + bookingId
                        : "/host/reservations";
                default -> bookingId != null && !bookingId.isBlank() ? "/trips/" + bookingId + "/manage" : "/trips";
            };
        }

        if (eventType.startsWith("HOST_PENALTY_")) {
            return "ADMIN".equals(role) ? "/admin/host-penalties" : "/host/reservations";
        }

        if ("REVIEW_CREATED".equals(eventType)) {
            return listingId != null && !listingId.isBlank() ? "/rooms/" + listingId : "/host/listings";
        }

        return null;
    }

    private String shortRef(String value) {
        if (value == null || value.isBlank()) {
            return "n/a";
        }
        return value.length() <= 8 ? value : value.substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private String listingName(Map<String, Object> payload) {
        String listingName = stringValue(payload.get("listingName"));
        if (listingName != null && !listingName.isBlank()) {
            return listingName;
        }

        String listingId = stringValue(payload.get("listingId"));
        return shortRef(listingId);
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String dateTimeValue(Object value) {
        LocalDateTime dateTime = parseDateTime(value);
        if (dateTime != null) {
            return dateTime.format(DISPLAY_DATE_TIME);
        }
        // Keep readable text we could not parse, but never show a raw JSON structure.
        return value instanceof CharSequence text && !text.toString().isBlank() ? text.toString() : null;
    }

    /** Accepts "2026-12-30T10:15:00" and Jackson's array form [2026, 12, 30, 10, 15]; null when neither. */
    private static LocalDateTime parseDateTime(Object value) {
        try {
            if (value instanceof CharSequence text) {
                return LocalDateTime.parse(text.toString().trim(), DateTimeFormatter.ISO_DATE_TIME);
            }
            if (value instanceof List<?> parts && parts.size() >= 5 && parts.size() <= 7
                    && parts.stream().allMatch(Number.class::isInstance)) {
                int[] p = parts.stream().mapToInt(part -> ((Number) part).intValue()).toArray();
                return LocalDateTime.of(p[0], p[1], p[2], p[3], p[4],
                        p.length > 5 ? p[5] : 0, p.length > 6 ? p[6] : 0);
            }
        } catch (DateTimeException ex) {
            log.debug("Ignoring unparseable date-time in notification payload");
        }
        return null;
    }

    private String moneyValue(Object value) {
        if (value == null) {
            return null;
        }
        try {
            BigDecimal amount = new BigDecimal(String.valueOf(value));
            return NumberFormat.getNumberInstance(Locale.US).format(amount);
        } catch (Exception ex) {
            return String.valueOf(value);
        }
    }

    private String suffixCurrency(String currency) {
        return currency == null || currency.isBlank() ? "" : " " + currency;
    }
}
