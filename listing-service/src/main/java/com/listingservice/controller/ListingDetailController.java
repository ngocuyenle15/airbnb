package com.listingservice.controller;

import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.ActivityEventType;
import com.listingservice.dto.request.HostBlockRequest;
import com.listingservice.dto.request.ListingBatchRequest;
import com.listingservice.dto.request.ListingCreationRequest;
import com.listingservice.dto.request.ListingFilterRequest;
import com.listingservice.dto.request.ListingActivityRequest;
import com.listingservice.dto.request.ListingSuspensionRequest;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.dto.request.ListingUpdateRequest;
import com.listingservice.dto.response.ApiResponse;
import com.listingservice.dto.response.CompositeListingResponse;
import com.listingservice.dto.response.HomeSectionResponse;
import com.listingservice.dto.response.ListingItemResponse;
import com.listingservice.dto.response.ListingResponse;
import com.listingservice.service.IListingService;
import com.listingservice.service.Impl.ListingDetailService;
import com.listingservice.security.CanManageListing;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/listings")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class ListingDetailController {

    private static final int DEFAULT_HOST_LISTINGS_PAGE_SIZE = 12;
    private static final int MAX_HOST_LISTINGS_PAGE_SIZE = 50;
    private static final Set<String> HOST_LISTINGS_SORT_FIELDS = Set.of(
            "createdAt",
            "title",
            "city",
            "status"
    );

    IListingService listingService;
    private final ListingDetailService listingDetailService;
    private final JwtDecoder jwtDecoder;

    @PreAuthorize("hasAuthority('ROLE_HOST')")
    @PostMapping
    public ResponseEntity<ApiResponse<ListingResponse>> createListing(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ListingCreationRequest request) {
        log.info("REST request to create listing: {}", request.getTitle());

        String keycloakUserId = jwt.getSubject();
        log.debug("Creating listing for host: {}", keycloakUserId);

        ListingResponse response = listingService.createListing(request, keycloakUserId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.<ListingResponse>builder()
                        .code(1000)
                        .message("Listing created successfully")
                        .data(response)
                        .build());
    }

    @CanManageListing
    @PutMapping("/{listingId}")
    public ResponseEntity<ApiResponse<ListingResponse>> updateListing(
            @PathVariable UUID listingId,
            @Valid @RequestBody ListingUpdateRequest request) {
        log.info("REST request to update listing ID: {}", listingId);
        ListingResponse response = listingService.updateListing(listingId, request);
        return ResponseEntity.ok(
                ApiResponse.<ListingResponse>builder()
                        .code(1000)
                        .message("Listing updated successfully")
                        .data(response)
                        .build());
    }

    @CanManageListing
    @DeleteMapping("/{listingId}")
    public ResponseEntity<ApiResponse<Void>> deleteListing(@PathVariable UUID listingId) {
        log.info("REST request to delete listing ID: {}", listingId);
        listingService.deleteListing(listingId);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing deleted successfully")
                        .build());
    }

    @GetMapping("/{listingId}")
    public ResponseEntity<ApiResponse<ListingResponse>> getListingById(
            @PathVariable UUID listingId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorizationHeader) {
        log.info("REST request to get listing ID: {}", listingId);
        String requesterId = resolveKeycloakUserId(jwt, authorizationHeader);
        boolean privileged = hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN", "SERVICE_BOOKING", "ROLE_SERVICE_BOOKING");
        ListingResponse response = listingService.getListingById(listingId, requesterId, privileged);
        return ResponseEntity.ok(
                ApiResponse.<ListingResponse>builder()
                        .code(1000)
                        .message("Listing retrieved successfully")
                        .data(response)
                        .build());
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/{listingId}/activity")
    public ResponseEntity<ApiResponse<Void>> trackListingActivity(
            @PathVariable UUID listingId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorizationHeader,
            @Valid @RequestBody ListingActivityRequest request) {
        listingService.recordListingActivity(
                listingId,
                resolveKeycloakUserId(jwt, authorizationHeader),
                request.eventType());
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing activity recorded")
                        .build());
    }

    /**
     * Batch API cho microservices (BookingService, PaymentService,...)
     */
    @PostMapping("/batch")
    public ResponseEntity<ApiResponse<List<ListingResponse>>> getListingsByIds(
            @Valid @RequestBody ListingBatchRequest request,
            @AuthenticationPrincipal Jwt jwt
    ) {
        log.info("Internal batch listing request: {}", request.listingIds().size());
        boolean includeNonActive = hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN", "SERVICE_BOOKING", "ROLE_SERVICE_BOOKING");

        return ResponseEntity.ok(ApiResponse.<List<ListingResponse>>builder()
                .data(listingService.getListingsByIds(request.listingIds(), includeNonActive))
                .build());
    }

    /**
     * L-6: paginated. The body keeps its old shape ({@code data} is still a plain array) so existing
     * callers keep working; they now get the first page (default 50, max 100, newest first) instead of
     * every ACTIVE listing. Paging metadata is returned in X-Total-Count / X-Page / X-Page-Size /
     * X-Has-More headers.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<ListingResponse>>> getAllListings(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        log.info("REST request to get listings page={}, size={}", page, size);
        Page<ListingResponse> response = listingService.getAllListings(page, size);
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(response.getTotalElements()))
                .header("X-Page", String.valueOf(response.getNumber()))
                .header("X-Page-Size", String.valueOf(response.getSize()))
                .header("X-Has-More", String.valueOf(response.hasNext()))
                .body(ApiResponse.<List<ListingResponse>>builder()
                        .code(1000)
                        .message("Listings retrieved successfully")
                        .data(response.getContent())
                        .build());
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @GetMapping("/admin")
    public ResponseEntity<ApiResponse<Page<ListingResponse>>> getAdminListings(
            @RequestParam(required = false) ListingStatus status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(required = false) Integer limit) {
        int pageSize = limit != null ? limit : size;
        Pageable pageable = PageRequest.of(
                Math.max(page, 0),
                Math.min(Math.max(pageSize, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt")
        );
        log.info("REST request to get admin listings status={}, keyword={}, page={}, size={}",
                status, keyword, pageable.getPageNumber(), pageable.getPageSize());
        Page<ListingResponse> response = listingService.getAdminListings(status, keyword, pageable);
        return ResponseEntity.ok(
                ApiResponse.<Page<ListingResponse>>builder()
                        .code(1000)
                        .message("Admin listings retrieved successfully")
                        .data(response)
                        .build());
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @GetMapping("/admin/items")
    public ResponseEntity<ApiResponse<Page<ListingItemResponse>>> getAdminListingItems(
            @RequestParam(required = false) ListingStatus status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(
                Math.max(page, 0),
                Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt")
        );
        log.info("REST request to get compact admin listings status={}, keyword={}, page={}, size={}",
                status, keyword, pageable.getPageNumber(), pageable.getPageSize());
        Page<ListingItemResponse> response = listingService.getAdminListingItems(status, keyword, pageable);
        return ResponseEntity.ok(
                ApiResponse.<Page<ListingItemResponse>>builder()
                        .code(1000)
                        .message("Compact admin listings retrieved successfully")
                        .data(response)
                        .build());
    }

    @GetMapping("/host/{hostId}")
    public ResponseEntity<ApiResponse<List<ListingResponse>>> getListingsByHost(
            @PathVariable String hostId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorizationHeader) {
        log.info("REST request to get listings by host ID: {}", hostId);
        String requesterId = resolveKeycloakUserId(jwt, authorizationHeader);
        boolean includeAllStatuses = hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN", "SERVICE_BOOKING", "ROLE_SERVICE_BOOKING")
                || (requesterId != null && requesterId.equals(hostId));
        List<ListingResponse> response = listingService.getListingsByHost(hostId, includeAllStatuses);
        return ResponseEntity.ok(
                ApiResponse.<List<ListingResponse>>builder()
                        .code(1000)
                        .message("Host listings retrieved successfully")
                        .data(response)
                        .build());
    }

    /**
     * Get paginated listings by host with optional status filter
     */
    @PreAuthorize("(#status != null and #status.equalsIgnoreCase('ACTIVE')) or hasAuthority('ROLE_ADMIN') or @listingAuthorizationService.isCurrentUser(#hostId, authentication)")
    @GetMapping("/host/{hostId}/paginated")
    public ResponseEntity<Page<ListingItemResponse>> getListingsByHostPaginated(
            @PathVariable String hostId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(defaultValue = "createdAt") String sort,
            @RequestParam(defaultValue = "DESC") String direction) {

        log.info("REST request to get paginated listings for host: {}, status: {}, keyword: {}", hostId, status, keyword);

        Sort.Direction sortDirection = parseSortDirection(direction);
        Pageable pageable = PageRequest.of(
                Math.max(0, page),
                normalizeHostListingsPageSize(size),
                Sort.by(sortDirection, normalizeHostListingsSort(sort))
        );

        ListingStatus listingStatus = null;
        if (status != null && !status.isBlank()) {
            try {
                listingStatus = ListingStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new com.listingservice.exception.AppException(com.listingservice.exception.ErrorCode.INVALID_LISTING_STATUS);
            }
        }
        Page<ListingItemResponse> response = listingService.getListingsByHostPaginated(hostId, listingStatus, keyword, pageable);

        return ResponseEntity.ok(response);
    }

    private int normalizeHostListingsPageSize(int size) {
        if (size < 1) {
            return DEFAULT_HOST_LISTINGS_PAGE_SIZE;
        }

        return Math.min(size, MAX_HOST_LISTINGS_PAGE_SIZE);
    }

    private String normalizeHostListingsSort(String sort) {
        return HOST_LISTINGS_SORT_FIELDS.contains(sort) ? sort : "createdAt";
    }

    private Sort.Direction parseSortDirection(String direction) {
        try {
            return Sort.Direction.fromString(direction);
        } catch (IllegalArgumentException ex) {
            return Sort.Direction.DESC;
        }
    }

    @GetMapping("/search")
    public ResponseEntity<ApiResponse<List<ListingResponse>>> searchListings(
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String country,
            @RequestParam(required = false) Integer maxGuests,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) BigDecimal latitude,
            @RequestParam(required = false) BigDecimal longitude,
            @RequestParam(required = false) Double radius,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        log.info("REST request to search listings - State: {}, Country: {}, Max Guests: {}, Min Price: {}, Max Price: {}, Latitude: {}, Longitude: {}, Radius: {}, CheckIn: {}, CheckOut: {}",
                state, country, maxGuests, minPrice, maxPrice, latitude, longitude, radius, checkIn, checkOut);
        List<ListingResponse> response = listingService.searchListings(
                state,
                country,
                maxGuests,
                minPrice,
                maxPrice,
                latitude,
                longitude,
                radius,
                checkIn,
                checkOut);
        return ResponseEntity.ok(
                ApiResponse.<List<ListingResponse>>builder()
                        .code(1000)
                        .message("Search results retrieved successfully")
                        .data(response)
                        .build());
    }

    @PostMapping("/search/filter")
    public ResponseEntity<ApiResponse<List<ListingResponse>>> searchListingsWithFilters(
            @Valid @RequestBody ListingFilterRequest request) {
        log.info("REST request to search listings with filters - keyword: {}, city: {}, state: {}, country: {}, guests: {}, minPrice: {}, maxPrice: {}, checkIn: {}, checkOut: {}",
                request.getKeyword(),
                request.getCity(),
                request.getState(),
                request.getCountry(),
                request.getGuests(),
                request.getMinPrice(),
                request.getMaxPrice(),
                request.getCheckIn(),
                request.getCheckOut());

        List<ListingResponse> response = listingService.searchListingsWithFilters(request);

        return ResponseEntity.ok(
                ApiResponse.<List<ListingResponse>>builder()
                        .code(1000)
                        .message("Search results retrieved successfully")
                        .data(response)
                        .build());
    }

    @GetMapping("/sections")
    public ApiResponse<List<HomeSectionResponse>> getHomeSections(
            @RequestParam(required = false) Integer limit,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorizationHeader) {
        return ApiResponse.<List<HomeSectionResponse>>builder()
                .data(listingService.getHomeSections(limit, resolveKeycloakUserId(jwt, authorizationHeader)))
                .build();
    }

    private String resolveKeycloakUserId(Jwt jwt, String authorizationHeader) {
        if (jwt != null && jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
            return jwt.getSubject();
        }

        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return null;
        }

        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty()) {
            return null;
        }

        try {
            return jwtDecoder.decode(token).getSubject();
        } catch (JwtException ex) {
            log.debug("Unable to resolve keycloak user id from bearer token", ex);
            return null;
        }
    }

    private boolean hasAdminRole(Jwt jwt) {
        return hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN");
    }

    private boolean hasAnyRealmRole(Jwt jwt, String... acceptedRoles) {
        if (jwt == null) {
            return false;
        }

        var realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Iterable<?> roles)) {
            return false;
        }

        for (Object role : roles) {
            for (String candidate : acceptedRoles) {
                if (candidate.equals(role)) {
                    return true;
                }
            }
        }
        return false;
    }

    @CanManageListing
    @PatchMapping("/{listingId}/activate")
    public ResponseEntity<ApiResponse<Void>> activateListing(@PathVariable UUID listingId) {
        log.info("REST request to activate listing ID: {}", listingId);
        listingService.activateListing(listingId);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing activated successfully")
                        .build());
    }

    @CanManageListing
    @PatchMapping("/{listingId}/deactivate")
    public ResponseEntity<ApiResponse<Void>> deactivateListing(@PathVariable UUID listingId) {
        log.info("REST request to deactivate listing ID: {}", listingId);
        listingService.deactivateListing(listingId);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing deactivated successfully")
                        .build());
    }

    // ROLE_SERVICE_BOOKING: booking-service applies automatic host-penalty suspensions.
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_SERVICE_BOOKING')")
    @PatchMapping("/{listingId}/suspend")
    public ResponseEntity<ApiResponse<Void>> suspendListing(
            @PathVariable UUID listingId,
            @Valid @RequestBody ListingSuspensionRequest request
    ) {
        log.info("REST request to suspend listing ID: {}", listingId);
        listingService.suspendListing(listingId, request);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing suspended successfully")
                        .build());
    }

    // ROLE_SERVICE_BOOKING: the admin screen goes through booking-service, which uses its service token.
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_SERVICE_BOOKING')")
    @PatchMapping("/{listingId}/unsuspend")
    public ResponseEntity<ApiResponse<Void>> unsuspendListing(
            @PathVariable UUID listingId,
            @Valid @RequestBody ListingUnsuspensionRequest request
    ) {
        log.info("REST request to unsuspend listing ID: {}", listingId);
        listingService.unsuspendListing(listingId, request);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing unsuspended successfully")
                        .build());
    }

    /** Called by user-service (admin's own token) after an account was blocked or unblocked. Idempotent. */
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @PatchMapping("/admin/hosts/{hostId}/blocked")
    public ResponseEntity<ApiResponse<Void>> setHostBlocked(
            @PathVariable String hostId,
            @Valid @RequestBody HostBlockRequest request
    ) {
        log.info("REST request to set host {} blocked={}", hostId, request.blocked());
        listingService.setHostBlocked(hostId, request.blocked());
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message(request.blocked() ? "Host listings hidden successfully" : "Host listings restored successfully")
                        .build());
    }

    /** Lightweight quote used by booking-service as the single source of truth for the charged price (B5). */
    @GetMapping("/{listingId}/price-quote")
    public CompositeListingResponse.PriceQuoteData getPriceQuote(
        @PathVariable UUID listingId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        return listingDetailService.getPriceQuote(listingId, checkIn, checkOut);
    }

    @GetMapping("/{listingId}/detail")
    public CompositeListingResponse getListingDetail(
        @PathVariable UUID listingId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
        @RequestParam(defaultValue = "1") Integer adults,
        @RequestParam(defaultValue = "0") Integer children,
        @RequestParam(defaultValue = "0") Integer infants,
        @RequestParam(defaultValue = "0") Integer pets ) {
        return listingDetailService.getDetail(listingId, checkIn, checkOut, adults, children, infants, pets);
    }
}
