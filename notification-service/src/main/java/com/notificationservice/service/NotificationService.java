package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.notificationservice.dto.NotificationResponse;
import com.notificationservice.model.NotificationDocument;
import com.notificationservice.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class NotificationService {
    private static final String RETIRED_MESSAGE_TYPE = "MESSAGE";
    private static final Set<String> SAFE_META_KEYS = Set.of(
            "bookingId",
            "listingId",
            "complaintId",
            "penaltyId",
            "status",
            "checkInDate",
            "checkOutDate",
            "listingName",
            "suspendedUntil",
            "points",
            "complaintType"
    );

    private final NotificationRepository notificationRepository;
    private final MongoTemplate mongoTemplate;

    @Transactional
    public NotificationDocument saveEvent(NotificationEvent event) {
        Map<String, Object> payload = event.getPayload() == null ? Map.of() : event.getPayload();
        Map<String, Object> meta = mergeMeta(event.getEventType(), event.getMeta(), payload, event.getRecipientRole());
        NotificationDocument document = NotificationDocument.builder()
                .userId(event.getRecipientId())
                .type(event.getEventType())
                .title(resolveTitle(event.getEventType(), event.getTitle(), payload))
                .message(resolveMessage(event.getEventType(), event.getMessage(), payload))
                .meta(meta)
                .read(false)
                .createdAt(event.getOccurredAt() == null ? Instant.now() : event.getOccurredAt())
                .updatedAt(Instant.now())
                .build();

        return notificationRepository.save(document);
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
        int safeLimit = Math.max(1, Math.min(limit, 100));
        var pageable = PageRequest.of(0, safeLimit, Sort.by(Sort.Direction.DESC, "createdAt"));
        var page = unreadOnly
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

        return page.getContent().stream().map(this::toResponse).toList();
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
        if ("REFUND_CREATED".equals(eventType)) {
            if (payload != null) {
                merged.putAll(payload);
            }
            if (meta != null) {
                merged.putAll(meta);
            }
        } else {
            copySafeMeta(payload, merged);
            copySafeMeta(meta, merged);
        }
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
        String totalAmount = moneyValue(payload.get("totalAmount"));
        String refundAmount = moneyValue(payload.get("refundAmount"));
        String checkInDate = stringValue(payload.get("checkInDate"));
        String checkOutDate = stringValue(payload.get("checkOutDate"));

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
            case "LISTING_SUSPENDED" ->
                    "Admin suspended \"" + listingName + "\""
                            + (stringValue(payload.get("suspendedUntil")) != null
                            ? " until " + stringValue(payload.get("suspendedUntil"))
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

        if (eventType == null) {
            return null;
        }

        if (eventType.startsWith("BOOKING_") && bookingId != null && !bookingId.isBlank()) {
            return switch (recipientRole == null ? "" : recipientRole.toUpperCase(Locale.ROOT)) {
                case "HOST" -> "/host/reservations/" + bookingId;
                case "ADMIN" -> "/admin/reservations";
                default -> "/trips/" + bookingId;
            };
        }

        if (("LISTING_SUSPENDED".equals(eventType) || "LISTING_UNSUSPENDED".equals(eventType))
                && "HOST".equalsIgnoreCase(recipientRole)) {
            return "/host/listings";
        }

        if ("REFUND_CREATED".equals(eventType) && bookingId != null && !bookingId.isBlank()) {
            return "/trips/" + bookingId;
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
