package com.bookingservice.security;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.Map;

/**
 * Realm roles that only Keycloak service accounts hold. A user token can never carry them,
 * unlike the old {@code azp == "payment_service"} string check (review finding S3).
 */
public final class ServiceRoles {

    public static final String SERVICE_PAYMENT = "SERVICE_PAYMENT";
    public static final String SERVICE_BOOKING = "SERVICE_BOOKING";

    private ServiceRoles() {
    }

    /**
     * Single admin rule for booking-service (K1). Before, BookingService upper-cased roles while
     * ComplaintService and HostPenaltyService compared exactly, so "admin" was admin in one place only.
     * Keycloak role names are case-sensitive: exact ADMIN or ROLE_ADMIN, same as payment/user-service.
     */
    public static boolean isAdmin(Jwt jwt) {
        return hasRealmRole(jwt, "ADMIN") || hasRealmRole(jwt, "ROLE_ADMIN");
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
}
