package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.ActivityEventType;
import com.listingservice.dto.request.ListingCreationRequest;
import com.listingservice.dto.request.ListingFilterRequest;
import com.listingservice.dto.request.ListingSuspensionRequest;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.dto.request.ListingUpdateRequest;
import com.listingservice.dto.response.HomeListingCardResponse;
import com.listingservice.dto.response.HomeSectionResponse;
import com.listingservice.dto.response.ListingHostResponse;
import com.listingservice.dto.response.ListingItemResponse;
import com.listingservice.dto.response.ListingResponse;
import com.listingservice.entity.BlockedHost;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.mapper.IListingMapper;
import com.listingservice.repository.BlockedHostRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.repository.projection.HomeDestinationCardProjection;
import com.listingservice.repository.projection.HomeDestinationProjection;
import com.listingservice.search.ListingSearchCriteria;
import com.listingservice.service.ActivityClient;
import com.listingservice.service.AvailabilityClient;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.IListingService;
import com.listingservice.service.ListingNotificationPublisher;
import com.listingservice.service.RecommendationClient;
import com.listingservice.service.RatingClient;
import com.listingservice.service.RecentlyViewedClient;
import com.listingservice.service.pricing.StayPriceCalculator;
import jakarta.persistence.criteria.Predicate;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class ListingService implements IListingService {

    static int DEFAULT_SECTION_LIMIT = 7;
    static int MAX_SECTION_LIMIT = 7;
    static int MAX_DESTINATION_SECTIONS = 6;
    static int PERSONALIZED_SECTION_LIMIT = 10;
    public static final int DEFAULT_PUBLIC_PAGE_SIZE = 50;
    public static final int MAX_PUBLIC_PAGE_SIZE = 100;
    // B7: availability (booking-service) is the only filter left in memory. Candidates are fetched
    // in windows until the requested page is filled, bounded by MAX_AVAILABILITY_WINDOWS (a window of
    // more than 100 listings is split into several booking-service calls by AvailabilityClient).
    public static final int AVAILABILITY_WINDOW_FACTOR = 3;
    public static final int MAX_AVAILABILITY_WINDOWS = 5;
    static final List<String> DESTINATION_TITLE_TEMPLATES = List.of(
            "Homes in %s",
            "Stays in %s",
            "Places to stay in %s",
            "Weekend escapes in %s",
            "Guest-loved homes in %s",
            "Comfortable stays in %s",
            "Homes you'll love in %s",
            "Relaxing stays in %s"
    );

    ListingRepository listingRepository;
    IListingMapper listingMapper;
    ActivityClient activityClient;
    RecommendationClient recommendationClient;
    RecentlyViewedClient recentlyViewedClient;
    @NonFinal
    @Autowired(required = false)
    ListingNotificationPublisher listingNotificationPublisher;
    RatingClient ratingClient;
    AvailabilityClient availabilityClient;
    HostProfileClient hostProfileClient;
    com.listingservice.repository.AvailabilityCalendarRepository availabilityCalendarRepository;
    BlockedHostRepository blockedHostRepository;

    @Override
    @Transactional
    public ListingResponse createListing(ListingCreationRequest request, String keycloakUserId) {
        log.info("Creating listing with title: {} for host: {}", request.getTitle(), keycloakUserId);

        Listing listing = listingMapper.toEntity(request);
        listing.setHostId(keycloakUserId);  // Set Keycloak user ID as hostId
        listing.setStatus(ListingStatus.DRAFT);
        // Q2: platform operates in Instant-Book-Only mode.
        listing.setInstantBook(true);
        validateCheckInWindow(listing);

        Listing savedListing = listingRepository.save(listing);
        log.info("Listing created with ID: {}", savedListing.getListingId());

        return listingMapper.toResponse(savedListing);
    }

    @Override
    @Transactional
    public ListingResponse updateListing(UUID listingId, ListingUpdateRequest request) {
        log.info("Updating listing ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));

        listingMapper.updateEntity(listing, request);
        listing.setInstantBook(true);
        validateCheckInWindow(listing);
        syncCheckInTimesToHouseRules(listing);

        Listing updatedListing = listingRepository.save(listing);
        log.info("Listing updated: {}", listingId);

        return listingMapper.toResponse(updatedListing);
    }

    private void syncCheckInTimesToHouseRules(Listing listing) {
        if (listing.getHouseRules() == null) {
            return;
        }
        if (listing.getCheckInStartTime() != null) {
            listing.getHouseRules().setCheckInFrom(listing.getCheckInStartTime());
        }
        if (listing.getCheckInEndTime() != null) {
            listing.getHouseRules().setCheckInTo(listing.getCheckInEndTime());
        }
        if (listing.getCheckOutTime() != null) {
            listing.getHouseRules().setCheckOutTime(listing.getCheckOutTime());
        }
    }

    @Override
    @Transactional
    public void deleteListing(UUID listingId) {
        log.info("Deleting listing ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        ensureHostMayChangeStatus(listing);
        if (availabilityClient.hasActiveBookings(listingId)) {
            throw new AppException(ErrorCode.LISTING_HAS_ACTIVE_BOOKINGS);
        }

        // L-4: soft delete. Wishlists, ratings, activity and past bookings in other services keep
        // pointing at this id, so the row stays. deletedAt hides it from every JPA query
        // (@SQLRestriction on Listing); INACTIVE additionally keeps it out of status-based native queries.
        listing.setDeletedAt(LocalDateTime.now(com.listingservice.scheduling.ListingSuspensionExpiryJob.BUSINESS_ZONE));
        listing.setStatus(ListingStatus.INACTIVE);
        listingRepository.save(listing);
        log.info("Listing soft-deleted: {}", listingId);
    }

    @Override
    public ListingResponse getListingById(UUID listingId) {
        return getListingById(listingId, null, false);
    }

    @Override
    public ListingResponse getListingById(UUID listingId, String requesterId, boolean administrator) {
        log.info("Getting listing by ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        boolean owner = requesterId != null && requesterId.equals(listing.getHostId());
        if (listing.getStatus() != ListingStatus.ACTIVE && !owner && !administrator) {
            throw new AppException(ErrorCode.LISTING_UNAVAILABLE);
        }
        ListingResponse response = listingMapper.toResponse(listing);
        if (!owner && !administrator) {
            sanitizePublicLocation(response);
        }
        response.setHost(loadHostSummary(listing.getHostId()));
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ListingResponse> getListingsByIds(List<UUID> listingIds) {
        return getListingsByIds(listingIds, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ListingResponse> getListingsByIds(List<UUID> listingIds, boolean includeNonActive) {
        if (listingIds == null || listingIds.isEmpty()) {
            return List.of();
        }

        log.info("Fetching listings by ids: {} includeNonActive={}", listingIds.size(), includeNonActive);

        if (includeNonActive) {
            return listingRepository.findAllById(listingIds).stream()
                    .map(listingMapper::toResponse)
                    .toList();
        }

        List<Listing> listings = listingRepository.findByListingIdInAndStatus(listingIds, ListingStatus.ACTIVE);

        return listings.stream()
                .map(this::toPublicResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ListingResponse> getAllListings(int page, int size) {
        // L-6: used to return every ACTIVE listing in one response. Now always a bounded page.
        Pageable pageable = PageRequest.of(
                Math.max(page, 0),
                size < 1 ? DEFAULT_PUBLIC_PAGE_SIZE : Math.min(size, MAX_PUBLIC_PAGE_SIZE),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("listingId"))
        );
        log.info("Getting active listings page={}, size={}", pageable.getPageNumber(), pageable.getPageSize());

        return listingRepository.findByStatus(ListingStatus.ACTIVE, pageable)
                .map(this::toPublicResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ListingResponse> getAdminListings(ListingStatus status, String keyword, Pageable pageable) {
        String normalizedKeyword = normalizeFilter(keyword);

        log.info("Getting admin listings status={}, keyword={}, page={}, size={}",
                status, normalizedKeyword, pageable.getPageNumber(), pageable.getPageSize());

        return listingRepository.findAll(adminListingSpecification(status, normalizedKeyword), pageable)
                .map(listingMapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ListingItemResponse> getAdminListingItems(ListingStatus status, String keyword, Pageable pageable) {
        String normalizedKeyword = normalizeFilter(keyword);

        log.info("Getting compact admin listings status={}, keyword={}, page={}, size={}",
                status, normalizedKeyword, pageable.getPageNumber(), pageable.getPageSize());

        if (normalizedKeyword != null) {
            return listingRepository.findAdminListingItemsByKeyword(
                    status,
                    "%" + normalizedKeyword.toLowerCase(Locale.ROOT) + "%",
                    pageable
            );
        }

        if (status != null) {
            return listingRepository.findAdminListingItemsByStatus(status, pageable);
        }

        return listingRepository.findAdminListingItems(pageable);
    }

    @Override
    public List<ListingResponse> getListingsByHost(String hostId) {
        return getListingsByHost(hostId, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ListingResponse> getListingsByHost(String hostId, boolean includeAllStatuses) {
        log.info("Getting listings by host ID: {} includeAllStatuses={}", hostId, includeAllStatuses);

        if (includeAllStatuses) {
            return listingRepository.findByHostId(hostId).stream()
                    .map(listingMapper::toResponse)
                    .toList();
        }

        return listingRepository.findByHostIdAndStatus(hostId, ListingStatus.ACTIVE).stream()
                .map(this::toPublicResponse)
                .toList();
    }

    @Override
        public List<ListingResponse> searchListings(
            String state,
            String country,
            Integer maxGuests,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            BigDecimal latitude,
            BigDecimal longitude,
            Double radius,
            LocalDate checkIn,
            LocalDate checkOut) {
        log.info("Searching listings - State: {}, Country: {}, Max Guests: {}, Min Price: {}, Max Price: {}, Latitude: {}, Longitude: {}, Radius: {}",
            state, country, maxGuests, minPrice, maxPrice, latitude, longitude, radius);

        if (checkIn != null && checkOut != null && StayPriceCalculator.exceedsMaxStay(checkIn, checkOut)) {
            throw new AppException(ErrorCode.INVALID_DATE_RANGE);
        }

        List<Listing> listings;

        if (latitude != null && longitude != null) {
            listings = listingRepository.findByLocationWithinRadius(latitude, longitude,
                    radius != null ? ListingSearchCriteria.atLeastMinRadius(radius) : 25.0, ListingStatus.ACTIVE);
        } else if (minPrice != null && maxPrice != null) {
            listings = listingRepository.findByPriceRangeAndStatus(minPrice, maxPrice, ListingStatus.ACTIVE);
        } else {
            listings = listingRepository.searchActiveListings(
                ListingStatus.ACTIVE,
                normalizeSearchLocation(state),
                normalizeFilter(country),
                maxGuests);
        }

        return filterAvailableForSearch(
            filterBySearchCriteria(listings, state, country, maxGuests, minPrice, maxPrice),
            checkIn,
            checkOut)
            .stream()
                .map(this::toPublicResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ListingResponse> searchListingsWithFilters(ListingFilterRequest request) {
        ListingFilterRequest safeRequest = request != null ? request : new ListingFilterRequest();

        log.info(
                "Advanced listing search - keyword={}, city={}, state={}, country={}, guests={}, price={}..{}, propertyTypes={}, roomTypes={}, checkIn={}, checkOut={}, limit={}",
                safeRequest.getKeyword(),
                safeRequest.getCity(),
                safeRequest.getState(),
                safeRequest.getCountry(),
                safeRequest.getGuests(),
                safeRequest.getMinPrice(),
                safeRequest.getMaxPrice(),
                safeRequest.getPropertyTypes(),
                safeRequest.getRoomTypes(),
                safeRequest.getCheckIn(),
                safeRequest.getCheckOut(),
                safeRequest.getLimit()
        );

        if (hasInvalidPriceRange(safeRequest)) {
            return List.of();
        }

        int limit = normalizeSearchLimit(safeRequest.getLimit());
        ListingSearchCriteria searchCriteria = ListingSearchCriteria.from(safeRequest, limit);
        boolean filterByAvailability = safeRequest.getCheckIn() != null && safeRequest.getCheckOut() != null;

        // B7: every attribute filter (incl. radius and amenities) runs in SQL, so the SQL window
        // already holds the first `limit` matches in sort order.
        if (!filterByAvailability) {
            return findListingsByIdsPreservingOrder(listingRepository.findCandidateIds(searchCriteria, 0, limit))
                    .stream()
                    .map(this::toPublicResponse)
                    .toList();
        }

        // Availability belongs to booking-service, so it stays in memory: page through the
        // SQL-ordered candidates until `limit` available listings are found (bounded).
        int windowSize = limit * AVAILABILITY_WINDOW_FACTOR;
        List<Listing> results = new ArrayList<>();
        for (int window = 0; window < MAX_AVAILABILITY_WINDOWS && results.size() < limit; window++) {
            List<UUID> candidateIds = listingRepository.findCandidateIds(searchCriteria, window * windowSize, windowSize);
            if (candidateIds.isEmpty()) {
                break;
            }

            List<Listing> available = filterAvailableForSearch(
                    findListingsByIdsPreservingOrder(candidateIds),
                    safeRequest.getCheckIn(),
                    safeRequest.getCheckOut()
            );
            available.stream().limit(limit - results.size()).forEach(results::add);

            if (candidateIds.size() < windowSize) {
                break;
            }
        }

        return results.stream()
                .map(this::toPublicResponse)
                .toList();
    }

    private ListingResponse toPublicResponse(Listing listing) {
        ListingResponse response = listingMapper.toResponse(listing);
        sanitizePublicLocation(response);
        return response;
    }

    private void sanitizePublicLocation(ListingResponse response) {
        String area = java.util.stream.Stream.of(response.getCity(), response.getState(), response.getCountry())
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.joining(", "));
        response.setAddress(area);
        response.setPostalCode(null);
        if (response.getLatitude() != null) {
            response.setLatitude(response.getLatitude().setScale(2, RoundingMode.HALF_UP));
        }
        if (response.getLongitude() != null) {
            response.setLongitude(response.getLongitude().setScale(2, RoundingMode.HALF_UP));
        }
    }

    private List<Listing> findListingsByIdsPreservingOrder(List<UUID> listingIds) {
        if (listingIds == null || listingIds.isEmpty()) {
            return List.of();
        }

        Map<UUID, Listing> listingsById = listingRepository.findByListingIdIn(listingIds)
                .stream()
                .collect(Collectors.toMap(
                        Listing::getListingId,
                        listing -> listing,
                        (left, right) -> left
                ));

        return listingIds.stream()
                .map(listingsById::get)
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    @Transactional
    public void activateListing(UUID listingId) {
        log.info("Activating listing ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        ensureHostMayChangeStatus(listing);
        if (isHostBlocked(listing.getHostId())) {
            throw new AppException(ErrorCode.LISTING_HOST_BLOCKED);
        }

        if (!isComplete(listing)) {
            throw new AppException(ErrorCode.LISTING_INCOMPLETE);
        }

        listing.setStatus(ListingStatus.ACTIVE);
        listingRepository.save(listing);

        log.info("Listing activated: {}", listingId);
    }

    @Override
    @Transactional
    public void deactivateListing(UUID listingId) {
        log.info("Deactivating listing ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        // Without this, SUSPENDED -> deactivate (INACTIVE) -> activate (ACTIVE) bypasses the suspension.
        ensureHostMayChangeStatus(listing);

        if (availabilityClient.hasActiveBookings(listingId)) {
            throw new AppException(ErrorCode.LISTING_HAS_ACTIVE_BOOKINGS);
        }

        listing.setStatus(ListingStatus.INACTIVE);
        listingRepository.save(listing);

        log.info("Listing deactivated: {}", listingId);
    }

    /** Same completeness rule for host activation and for restoring a listing after a suspension. */
    static boolean isComplete(Listing listing) {
        boolean hasValidPricing = listing.getPricing() != null
                && listing.getPricing().getBasePrice() != null
                && listing.getPricing().getBasePrice().signum() > 0;
        boolean hasPhoto = listing.getPhotos() != null && !listing.getPhotos().isEmpty();
        boolean hasHouseRules = listing.getHouseRules() != null;
        return hasValidPricing && hasPhoto && hasHouseRules;
    }

    /**
     * activate/deactivate are host operations. A SUSPENDED or PENDING_APPROVAL listing can only
     * leave that state through the admin endpoints (unsuspend / approval), never through these.
     */
    private void ensureHostMayChangeStatus(Listing listing) {
        ListingStatus status = listing.getStatus();
        if (status == ListingStatus.SUSPENDED || status == ListingStatus.PENDING_APPROVAL) {
            throw new AppException(ErrorCode.LISTING_STATUS_LOCKED);
        }
    }

    @Override
    @Transactional
    public void suspendListing(UUID listingId, ListingSuspensionRequest request) {
        log.info("Suspending listing ID: {} until {} reason={}", listingId, request.getSuspendedUntil(), request.getReason());

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));

        // A listing that is only hidden by a host block has no running moderation suspension to extend.
        boolean alreadySuspended = listing.getStatus() == ListingStatus.SUSPENDED && !isHiddenByHostBlock(listing);
        LocalDateTime suspendedUntil = request.getSuspendedUntil();
        if (alreadySuspended && !Boolean.TRUE.equals(request.getOverrideExisting())) {
            suspendedUntil = laterSuspensionEnd(listing.getSuspendedUntil(), suspendedUntil);
        }
        if (listing.getStatus() != ListingStatus.SUSPENDED) {
            listing.setStatusBeforeSuspension(listing.getStatus());
        }
        listing.setStatus(ListingStatus.SUSPENDED);
        listing.setSuspendedUntil(suspendedUntil);
        listing.setHiddenByHostBlock(false);
        listingRepository.save(listing);
        if (listingNotificationPublisher != null) {
            listingNotificationPublisher.publishDirectAdminStatusEvent(
                    "LISTING_SUSPENDED",
                    listingId,
                    listing.getHostId(),
                    listing.getTitle(),
                    request.getReason(),
                    suspendedUntil);
        }

        log.info("Listing suspended: {} until {}", listingId, suspendedUntil);
    }

    /** null means indefinite and always wins. */
    private static LocalDateTime laterSuspensionEnd(LocalDateTime current, LocalDateTime requested) {
        if (current == null || requested == null) {
            return null;
        }
        return requested.isAfter(current) ? requested : current;
    }

    @Override
    @Transactional
    public void unsuspendListing(UUID listingId, ListingUnsuspensionRequest request) {
        log.info("Unsuspending listing ID: {}", listingId);

        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        if (listing.getStatus() != ListingStatus.SUSPENDED) {
            // Previously any status (e.g. an incomplete DRAFT) was forced to ACTIVE here.
            throw new AppException(ErrorCode.LISTING_NOT_SUSPENDED);
        }
        if (isHiddenByHostBlock(listing)) {
            throw new AppException(ErrorCode.LISTING_HOST_BLOCKED);
        }

        liftSuspension(listing);
        listingRepository.save(listing);
        if (listingNotificationPublisher != null) {
            listingNotificationPublisher.publishDirectAdminStatusEvent(
                    "LISTING_UNSUSPENDED",
                    listingId,
                    listing.getHostId(),
                    listing.getTitle(),
                    request != null ? request.getReason() : null,
                    null);
        }

        log.info("Listing unsuspended: {} -> {} reason={}", listingId, listing.getStatus(), request.getReason());
    }

    @Override
    @Transactional
    public int liftExpiredSuspensions(LocalDateTime now) {
        List<Listing> expired = listingRepository.findByStatusAndSuspendedUntilLessThanEqual(ListingStatus.SUSPENDED, now);
        for (Listing listing : expired) {
            liftSuspension(listing);
            log.info("Suspension of listing {} expired; restored to {}", listing.getListingId(), listing.getStatus());
        }
        if (!expired.isEmpty()) {
            listingRepository.saveAll(expired);
        }
        return expired.size();
    }

    /**
     * L-3 / LIST-08: lifting a suspension (admin unsuspend or expiry job) goes back to the status the
     * listing had before. While the host account is blocked a listing that would become public stays
     * hidden, and is restored by the unblock instead.
     */
    private void liftSuspension(Listing listing) {
        ListingStatus restored = statusAfterSuspension(listing);
        listing.setSuspendedUntil(null);
        if (restored == ListingStatus.ACTIVE && isHostBlocked(listing.getHostId())) {
            listing.setHiddenByHostBlock(true);
            return;
        }
        restoreStatus(listing, restored);
    }

    /**
     * ACTIVE only when the listing was ACTIVE and still passes the activation completeness check
     * (otherwise INACTIVE, and the host completes and activates it normally). Rows suspended before
     * the previous status was recorded are treated as formerly ACTIVE, as they always were.
     */
    private static ListingStatus statusAfterSuspension(Listing listing) {
        ListingStatus previous = listing.getStatusBeforeSuspension();
        if (previous != null && previous != ListingStatus.ACTIVE) {
            return previous;
        }
        return isComplete(listing) ? ListingStatus.ACTIVE : ListingStatus.INACTIVE;
    }

    private static void restoreStatus(Listing listing, ListingStatus status) {
        listing.setStatus(status);
        listing.setStatusBeforeSuspension(null);
        listing.setHiddenByHostBlock(false);
    }

    private static boolean isHiddenByHostBlock(Listing listing) {
        return Boolean.TRUE.equals(listing.getHiddenByHostBlock());
    }

    private boolean isHostBlocked(String hostId) {
        return hostId != null && blockedHostRepository.existsById(hostId);
    }

    /**
     * C12: a blocked host's ACTIVE listings become SUSPENDED (so every status-based query and
     * booking-service treat them as unbookable) with hiddenByHostBlock set. Moderation suspensions are
     * left alone, and unblocking restores only the listings carrying the flag.
     */
    @Override
    @Transactional
    public void setHostBlocked(String hostId, boolean blocked) {
        if (blocked) {
            if (!blockedHostRepository.existsById(hostId)) {
                blockedHostRepository.save(new BlockedHost(hostId,
                        LocalDateTime.now(com.listingservice.scheduling.ListingSuspensionExpiryJob.BUSINESS_ZONE)));
            }
        } else if (blockedHostRepository.existsById(hostId)) {
            blockedHostRepository.deleteById(hostId);
        }

        int changed = 0;
        for (Listing listing : listingRepository.findByHostIdForBlockChange(hostId)) {
            if (blocked && listing.getStatus() == ListingStatus.ACTIVE) {
                listing.setStatusBeforeSuspension(ListingStatus.ACTIVE);
                listing.setStatus(ListingStatus.SUSPENDED);
                listing.setSuspendedUntil(null);
                listing.setHiddenByHostBlock(true);
                changed++;
            } else if (!blocked && isHiddenByHostBlock(listing)) {
                restoreStatus(listing, statusAfterSuspension(listing));
                changed++;
            }
        }
        log.info("Host {} blocked={}: {} listing(s) changed", hostId, blocked, changed);
    }

    @Override
    public List<HomeSectionResponse> getHomeSections(Integer limitPerSection, String keycloakUserId) {
        int safeLimit = normalizeLimit(limitPerSection);
        List<HomeSectionResponse> sections = new java.util.ArrayList<>();

        if (hasKeycloakUserId(keycloakUserId)) {
            buildRecommendationSection(keycloakUserId, PERSONALIZED_SECTION_LIMIT).ifPresent(sections::add);
            buildRecentlyViewedSection(keycloakUserId, PERSONALIZED_SECTION_LIMIT).ifPresent(sections::add);
        }

        sections.addAll(buildDestinationSections(safeLimit));

        applyRatings(sections);
        return sections;
    }

    @Override
    public void recordListingActivity(UUID listingId, String keycloakUserId, ActivityEventType eventType) {
        if (listingId == null || keycloakUserId == null || keycloakUserId.isBlank() || eventType == null) {
            return;
        }
        // Ignore self-views by the listing owner so host previews do not pollute Recently Viewed / CF.
        if (eventType == ActivityEventType.VIEW && listingRepository.existsByListingIdAndHostId(listingId, keycloakUserId)) {
            return;
        }
        activityClient.recordActivity(keycloakUserId, listingId, eventType);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ListingItemResponse> getListingsByHostPaginated(String hostId, ListingStatus status, String keyword, Pageable pageable) {
        log.info("Getting paginated listings for host: {}, status: {}, keyword: {}, page: {}, size: {}",
                hostId, status, keyword, pageable.getPageNumber(), pageable.getPageSize());

        String normalizedKeyword = keyword != null && !keyword.isBlank() ? keyword.trim() : null;
        Page<ListingItemResponse> listingsPage;
        if (normalizedKeyword != null) {
            listingsPage = listingRepository.findHostListingItemsByKeyword(
                    hostId,
                    status,
                    "%" + normalizedKeyword.toLowerCase() + "%",
                    pageable
            );
        } else if (status != null) {
            listingsPage = listingRepository.findHostListingItemsByStatus(hostId, status, pageable);
        } else {
            listingsPage = listingRepository.findHostListingItems(hostId, pageable);
        }

        enrichListingRatings(listingsPage.getContent());
        return listingsPage;
    }

    private List<HomeSectionResponse> buildDestinationSections(int limitPerSection) {
        int fetchLimitPerDestination = limitPerSection + 1;
        List<HomeDestinationProjection> destinations = listingRepository.findTopActiveDestinations(
                ListingStatus.ACTIVE.name(),
                PageRequest.of(0, MAX_DESTINATION_SECTIONS)
        );

        if (destinations == null || destinations.isEmpty()) {
            return List.of();
        }

        Map<String, HomeDestinationProjection> destinationsByKey = new LinkedHashMap<>();
        List<String> destinationKeys = new ArrayList<>();
        for (HomeDestinationProjection destination : destinations) {
            if (destination == null) {
                continue;
            }

            String exactKey = destination.getDestinationKey();
            if (exactKey != null && !exactKey.isBlank()) {
                destinationKeys.add(exactKey);
            }

            String canonicalKey = normalizeDestinationKey(destination.getCity(), destination.getCountry());
            if (canonicalKey != null && !destinationsByKey.containsKey(canonicalKey)) {
                destinationsByKey.put(canonicalKey, destination);
            }
        }

        if (destinationKeys.isEmpty() || destinationsByKey.isEmpty()) {
            return List.of();
        }

        List<HomeListingCardResponse> cards = listingRepository.findHomeCardsByDestinations(
                        destinationKeys,
                        ListingStatus.ACTIVE.name(),
                        fetchLimitPerDestination
                )
                .stream()
                .map(this::toHomeCard)
                .toList();

        if (cards.isEmpty()) {
            return List.of();
        }

        Map<String, List<HomeListingCardResponse>> cardsByDestinationKey = cards.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(
                        card -> normalizeDestinationKey(card.getCity(), card.getCountry()),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));

        return destinationsByKey.values().stream()
                .map(destination -> buildDestinationSection(
                        destination,
                        cardsByDestinationKey.get(normalizeDestinationKey(destination.getCity(), destination.getCountry())),
                        limitPerSection
                ))
                .flatMap(Optional::stream)
                .toList();
    }

    private Optional<HomeSectionResponse> buildDestinationSection(
            HomeDestinationProjection destination,
            List<HomeListingCardResponse> listings,
            int limitPerSection
    ) {
        if (destination == null || listings == null || listings.isEmpty()) {
            return Optional.empty();
        }

        String city = normalizeFilter(destination.getCity());
        String country = normalizeFilter(destination.getCountry());
        String destinationKey = normalizeDestinationKey(city, country);
        String locationLabel = formatDestinationLabel(city, country);
        List<HomeListingCardResponse> visibleListings = limitUniqueCards(listings, limitPerSection);

        if (destinationKey == null || locationLabel == null || visibleListings.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(HomeSectionResponse.builder()
                .sectionKey("browse-" + slugify(destinationKey))
                .title(buildDestinationTitle(locationLabel, destinationKey))
                .city(city)
                .state(city)
                .country(country)
                .viewAllHref(buildSearchHref(locationLabel))
                .hasMore(listings.stream()
                        .filter(Objects::nonNull)
                        .map(HomeListingCardResponse::getListingId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .count() > limitPerSection)
                .listings(visibleListings)
                .build());
    }

    private Optional<HomeSectionResponse> buildRecommendationSection(String userId, int limit) {
        List<UUID> recommendedIds = recommendationClient.getRecommendedListingIds(userId, Math.min(limit * 2, 100));
        if (recommendedIds.isEmpty()) {
            return Optional.empty();
        }

        Map<UUID, Listing> listingsById = listingRepository.findByListingIdIn(recommendedIds).stream()
                .filter(listing -> listing.getStatus() == ListingStatus.ACTIVE)
                .collect(Collectors.toMap(
                        Listing::getListingId,
                        listing -> listing,
                        (left, right) -> left,
                        LinkedHashMap::new
                ));

        List<HomeListingCardResponse> cards = recommendedIds.stream()
                .map(listingsById::get)
                .filter(Objects::nonNull)
                .limit(limit)
                .map(this::toHomeCard)
                .toList();

        if (cards.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(HomeSectionResponse.builder()
                .sectionKey("recommendations-for-you")
                .title("Recommended for you")
                .city(null)
                .viewAllHref(null)
                .hasMore(false)
                .listings(cards)
                .build());
    }

    private Optional<HomeSectionResponse> buildRecentlyViewedSection(String userId, int limit) {
        List<UUID> recentlyViewedIds = recentlyViewedClient.getRecentlyViewedListingIds(userId, Math.min(limit * 2, 100));
        if (recentlyViewedIds.isEmpty()) {
            return Optional.empty();
        }

        Map<UUID, Listing> listingsById = listingRepository.findByListingIdIn(recentlyViewedIds).stream()
                .filter(listing -> listing.getStatus() == ListingStatus.ACTIVE)
                .collect(Collectors.toMap(
                        Listing::getListingId,
                        listing -> listing,
                        (left, right) -> left,
                        LinkedHashMap::new
                ));

        List<HomeListingCardResponse> cards = recentlyViewedIds.stream()
                .map(listingsById::get)
                .filter(Objects::nonNull)
                .limit(limit)
                .map(this::toHomeCard)
                .toList();

        if (cards.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(HomeSectionResponse.builder()
                .sectionKey("recently-viewed")
                .title("Recently viewed")
                .city(null)
                .viewAllHref(null)
                .hasMore(false)
                .listings(cards)
                .build());
    }

    private HomeListingCardResponse toHomeCard(Listing listing) {
        return HomeListingCardResponse.builder()
                .listingId(listing.getListingId())
                .title(listing.getTitle())
                .city(listing.getCity())
                .state(listing.getState())
                .country(listing.getCountry())
                .coverImageUrl(resolveCoverImageUrl(listing))
                .basePrice(listing.getPricing() != null ? listing.getPricing().getBasePrice() : null)
                .rating(null)
                .currency(listing.getPricing() != null ? listing.getPricing().getCurrency() : null)
                .maxGuests(listing.getMaxGuests())
                .instantBook(listing.getInstantBook())
                .build();
    }

    private HomeListingCardResponse toHomeCard(HomeDestinationCardProjection projection) {
        if (projection == null) {
            return null;
        }

        return HomeListingCardResponse.builder()
                .listingId(projection.getListingId())
                .title(projection.getTitle())
                .city(projection.getCity())
                .state(projection.getState())
                .country(projection.getCountry())
                .coverImageUrl(projection.getCoverImageUrl())
                .basePrice(projection.getBasePrice())
                .rating(null)
                .currency(projection.getCurrency())
                .maxGuests(projection.getMaxGuests())
                .instantBook(projection.getInstantBook())
                .build();
    }

    private void applyRatings(List<HomeSectionResponse> sections) {
        if (sections == null || sections.isEmpty()) {
            return;
        }

        List<HomeListingCardResponse> cards = sections.stream()
                .filter(Objects::nonNull)
                .flatMap(section -> section.getListings() == null
                        ? java.util.stream.Stream.empty()
                        : section.getListings().stream())
                .toList();

        if (cards.isEmpty()) {
            return;
        }

        List<UUID> listingIds = cards.stream()
                .map(HomeListingCardResponse::getListingId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<String, RatingClient.ListingRatingSummary> ratingSummaries = ratingClient.getListingRatingSummaries(listingIds);

        cards.forEach(item -> {
            RatingClient.ListingRatingSummary ratingSummary = ratingSummaries.get(
                    item.getListingId() != null ? item.getListingId().toString() : null);
            BigDecimal rating = ratingSummary != null ? ratingSummary.getOverallRating() : BigDecimal.ZERO;
            item.setRating(rating);
        });
    }

    private String resolveCoverImageUrl(Listing listing) {
        if (listing == null || listing.getPhotos() == null || listing.getPhotos().isEmpty()) {
            return null;
        }

        return listing.getPhotos().stream()
                .filter(Objects::nonNull)
                .sorted(Comparator
                        .comparing((ListingPhoto photo) -> !Boolean.TRUE.equals(photo.getIsCover()))
                        .thenComparing(photo -> photo.getDisplayOrder() == null ? Integer.MAX_VALUE : photo.getDisplayOrder()))
                .map(ListingPhoto::getPhotoUrl)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private void applyRatingSummary(ListingItemResponse item, RatingClient.ListingRatingSummary ratingSummary) {
        RatingClient.ListingRatingSummary safeRatingSummary = ratingSummary != null
                ? ratingSummary
                : new RatingClient.ListingRatingSummary(BigDecimal.ZERO, 0L);

        item.setAvgRating(safeRatingSummary.getOverallRating().doubleValue());
        item.setReviewCount(safeRatingSummary.getReviewCount());
    }

    private void enrichListingRatings(List<ListingItemResponse> items) {
        if (items == null || items.isEmpty()) {
            return;
        }

        List<UUID> listingIds = items.stream()
                .map(ListingItemResponse::getId)
                .filter(id -> id != null && !id.isBlank())
                .map(id -> {
                    try {
                        return UUID.fromString(id);
                    } catch (IllegalArgumentException ex) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .toList();

        if (listingIds.isEmpty()) {
            return;
        }

        Map<String, RatingClient.ListingRatingSummary> ratingSummaries =
                ratingClient.getListingRatingSummaries(listingIds);

        items.forEach(item -> {
            if (item == null || item.getId() == null) {
                return;
            }

            RatingClient.ListingRatingSummary ratingSummary = ratingSummaries.get(item.getId());
            applyRatingSummary(item, ratingSummary);
        });
    }

    private ListingHostResponse loadHostSummary(String hostId) {
        if (hostId == null || hostId.isBlank()) {
            return null;
        }

        try {
            var profile = hostProfileClient.getHostProfile(hostId);
            if (profile == null) {
                return null;
            }

            return ListingHostResponse.builder()
                    .userId(profile.getUserId())
                    .keycloakUserId(hostId)
                    .fullName(profile.getFullName())
                    .avatarUrl(profile.getAvatarUrl())
                    .superHost(profile.getSuperHost())
                    .joinedAt(profile.getJoinedAt())
                    .build();
        } catch (RuntimeException ex) {
            log.warn("Failed to load host summary for listing hostId={}", hostId, ex);
            return null;
        }
    }

    private boolean hasInvalidPriceRange(ListingFilterRequest request) {
        return request.getMinPrice() != null
                && request.getMaxPrice() != null
                && request.getMinPrice().compareTo(request.getMaxPrice()) > 0;
    }

    private int normalizeSearchLimit(Integer limit) {
        if (limit == null || limit < 1) {
            return 50;
        }

        return Math.min(limit, 100);
    }

    private Specification<Listing> adminListingSpecification(ListingStatus status, String keyword) {
        return (root, query, criteriaBuilder) -> {
            if (query != null) {
                query.distinct(true);
            }

            List<Predicate> predicates = new ArrayList<>();

            if (status != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), status));
            }

            if (keyword != null) {
                String pattern = "%" + keyword.toLowerCase(Locale.ROOT) + "%";
                predicates.add(criteriaBuilder.or(
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("title")), pattern),
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("city")), pattern),
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("country")), pattern),
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("hostId")), pattern)
                ));
            }

            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private int normalizeLimit(Integer limitPerSection) {
        if (limitPerSection == null || limitPerSection < 1) {
            return DEFAULT_SECTION_LIMIT;
        }

        return Math.min(limitPerSection, MAX_SECTION_LIMIT);
    }

    private boolean hasKeycloakUserId(String keycloakUserId) {
        return keycloakUserId != null && !keycloakUserId.isBlank();
    }

    private String buildDestinationTitle(String locationLabel, String destinationKey) {
        if (locationLabel == null || locationLabel.isBlank() || destinationKey == null || destinationKey.isBlank()) {
            return null;
        }

        String template = DESTINATION_TITLE_TEMPLATES.get(
                Math.floorMod(destinationKey.hashCode(), DESTINATION_TITLE_TEMPLATES.size())
        );
        return template.formatted(locationLabel);
    }

    private String formatDestinationLabel(String city, String country) {
        if (city != null && !city.isBlank()) {
            return city;
        }

        if (country != null && !country.isBlank()) {
            return country;
        }

        return null;
    }

    private String buildSearchHref() {
        return "/search";
    }

    private String buildSearchHref(String query) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/search");

        if (query != null && !query.isBlank()) {
            builder.queryParam("q", query);
        }

        return builder.build().encode().toUriString();
    }

    private String normalizeDestinationKey(String city, String country) {
        String normalizedCity = normalizeFilter(city);
        String normalizedCountry = normalizeFilter(country);

        if (normalizedCity == null && normalizedCountry == null) {
            return null;
        }

        if (normalizedCity == null) {
            return slugify(normalizedCountry);
        }

        if (normalizedCountry == null) {
            return slugify(normalizedCity);
        }

        return slugify(normalizedCity) + "|" + slugify(normalizedCountry);
    }

    private List<HomeListingCardResponse> limitUniqueCards(List<HomeListingCardResponse> cards, int limit) {
        if (cards == null || cards.isEmpty() || limit < 1) {
            return List.of();
        }

        Map<UUID, HomeListingCardResponse> uniqueCards = new LinkedHashMap<>();
        for (HomeListingCardResponse card : cards) {
            if (card == null || card.getListingId() == null) {
                continue;
            }

            uniqueCards.putIfAbsent(card.getListingId(), card);
            if (uniqueCards.size() >= limit) {
                break;
            }
        }

        return new ArrayList<>(uniqueCards.values());
    }

    private String slugify(String value) {
        if (value == null) {
            return null;
        }

        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");

        return normalized.isBlank() ? "section" : normalized;
    }

    private boolean matchesIgnoreCase(String actual, String expected) {
        return expected == null || expected.isBlank()
                || actual != null && actual.equalsIgnoreCase(expected.trim());
    }

    private boolean matchesLocationCompact(String actual, String expected) {
        return expected == null || expected.isBlank()
                || actual != null && compactText(actual).equals(compactText(expected));
    }

    private List<Listing> filterBySearchCriteria(
            List<Listing> listings,
            String state,
            String country,
            Integer maxGuests,
            BigDecimal minPrice,
            BigDecimal maxPrice) {
        String normalizedState = normalizeSearchLocation(state);
        String normalizedCountry = normalizeFilter(country);

        return listings.stream()
            .filter(listing -> matchesLocationCompact(listing.getState(), normalizedState))
                .filter(listing -> matchesIgnoreCase(listing.getCountry(), normalizedCountry))
                .filter(listing -> maxGuests == null || listing.getMaxGuests() >= maxGuests)
                .filter(listing -> {
                    if (minPrice == null && maxPrice == null) {
                        return true;
                    }

                    if (listing.getPricing() == null || listing.getPricing().getBasePrice() == null) {
                        return false;
                    }

                    BigDecimal basePrice = listing.getPricing().getBasePrice();
                    boolean matchesMinPrice = minPrice == null || basePrice.compareTo(minPrice) >= 0;
                    boolean matchesMaxPrice = maxPrice == null || basePrice.compareTo(maxPrice) <= 0;
                    return matchesMinPrice && matchesMaxPrice;
                })
                .toList();
    }

    private List<Listing> filterAvailableForSearch(List<Listing> listings, LocalDate checkIn, LocalDate checkOut) {
        if (checkIn == null || checkOut == null) {
            return listings;
        }

        if (!checkOut.isAfter(checkIn) || listings.isEmpty()) {
            return List.of();
        }

        List<UUID> listingIds = listings.stream().map(Listing::getListingId).toList();
        Set<UUID> hostBlockedIds = availabilityCalendarRepository == null
                ? Set.of()
                : new HashSet<>(availabilityCalendarRepository.findBlockedListingIdsInRange(
                        listingIds, checkIn, checkOut.minusDays(1),
                        (int) ChronoUnit.DAYS.between(checkIn, checkOut)));

        List<Listing> openOnHostCalendar = listings.stream()
                .filter(listing -> !hostBlockedIds.contains(listing.getListingId()))
                .toList();
        if (openOnHostCalendar.isEmpty()) {
            return List.of();
        }

        Map<String, Boolean> availabilityByListingId = availabilityClient.getAvailability(
                openOnHostCalendar.stream().map(Listing::getListingId).toList(),
                checkIn,
                checkOut);

        return openOnHostCalendar.stream()
                .filter(listing -> availabilityByListingId.getOrDefault(listing.getListingId().toString(), false))
                .toList();
    }

    private String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String normalizeSearchLocation(String value) {
        return value == null || value.isBlank() ? null : compactText(value);
    }

    private String compactText(String value) {
        if (value == null) {
            return null;
        }

        String normalized = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd');
        return normalized.replaceAll("\\s+", "");
    }

    private void validateCheckInWindow(Listing listing) {
        if (listing.getCheckInStartTime() == null || listing.getCheckInEndTime() == null) {
            return;
        }

        if (!listing.getCheckInStartTime().isBefore(listing.getCheckInEndTime())) {
            throw new AppException(ErrorCode.INVALID_CHECK_IN_TIME);
        }
    }
}
