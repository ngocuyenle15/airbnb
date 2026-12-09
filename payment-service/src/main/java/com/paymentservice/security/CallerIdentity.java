package com.paymentservice.security;

import com.paymentservice.exception.BusinessException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Resolves the caller's identity from the validated JWT.
 * Identity must never come from request parameters (IDOR).
 */
public final class CallerIdentity {

    /** Realm role held only by the booking_service service account. */
    public static final String SERVICE_BOOKING = "SERVICE_BOOKING";

    private CallerIdentity() {
    }

    /** Exact, case-sensitive match on realm_access.roles. */
    public static boolean hasRealmRole(Jwt jwt, String role) {
        if (jwt == null) {
            return false;
        }
        Object realmAccess = jwt.getClaim("realm_access");
        if (!(realmAccess instanceof Map<?, ?> realmAccessMap)) {
            return false;
        }
        Object roles = realmAccessMap.get("roles");
        return roles instanceof Collection<?> roleCollection && roleCollection.contains(role);
    }

    public static void requireRealmRole(Jwt jwt, String role) {
        if (jwt == null) {
            throw BusinessException.unauthenticated("Authentication is required");
        }
        if (!hasRealmRole(jwt, role)) {
            throw BusinessException.forbidden("This endpoint is reserved for an internal service");
        }
    }

    public static UUID requireUserId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw BusinessException.unauthenticated("Authentication is required");
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException exception) {
            throw BusinessException.forbidden("Token subject is not a user id");
        }
    }

    /** Same rule as PaymentAdminController.requireAdmin: realm role ADMIN or ROLE_ADMIN, exact match. */
    public static boolean isAdmin(Jwt jwt) {
        if (jwt == null) {
            return false;
        }
        Object realmAccess = jwt.getClaim("realm_access");
        if (!(realmAccess instanceof Map<?, ?> realmAccessMap)) {
            return false;
        }
        Object roles = realmAccessMap.get("roles");
        if (!(roles instanceof Collection<?> roleCollection)) {
            return false;
        }
        return roleCollection.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .anyMatch(role -> role.equals("ADMIN") || role.equals("ROLE_ADMIN"));
    }

    public static void requireAdmin(Jwt jwt) {
        requireUserId(jwt);
        if (!isAdmin(jwt)) {
            throw BusinessException.forbidden("Admin role is required");
        }
    }

    /** Allows the call when the caller is the given user or an admin. */
    public static void requireSelfOrAdmin(Jwt jwt, UUID userId) {
        UUID callerId = requireUserId(jwt);
        if (!callerId.equals(userId) && !isAdmin(jwt)) {
            throw BusinessException.forbidden("You can only access your own payment data");
        }
    }

    /** Allows the call when the caller is one of the parties or an admin. */
    public static void requireAnyPartyOrAdmin(Jwt jwt, UUID... parties) {
        UUID callerId = requireUserId(jwt);
        if (isAdmin(jwt)) {
            return;
        }
        for (UUID party : parties) {
            if (callerId.equals(party)) {
                return;
            }
        }
        throw BusinessException.forbidden("You can only access your own payment data");
    }
}
