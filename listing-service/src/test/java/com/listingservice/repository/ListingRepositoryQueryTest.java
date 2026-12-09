package com.listingservice.repository;

import com.listingservice.constant.AmenityCategory;
import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.dto.request.ListingFilterRequest;
import com.listingservice.entity.Amenity;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingAmenity;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.search.ListingSearchCriteria;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real JPA queries against H2 (PostgreSQL mode, test profile).
 * fail_on_pagination_over_collection_fetch turns HHH90003004 (in-memory pagination, L-5) into an error.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true")
class ListingRepositoryQueryTest {

    private static final BigDecimal HANOI_LAT = new BigDecimal("21.0285");
    private static final BigDecimal HANOI_LON = new BigDecimal("105.8542");

    @Autowired
    private ListingRepository listingRepository;
    @Autowired
    private EntityManager entityManager;

    private int sequence;

    private Listing persistListing(BigDecimal latitude, BigDecimal longitude, boolean instantBook, ListingStatus status) {
        Listing listing = Listing.builder()
                .hostId("host-1")
                .title("Listing " + (++sequence))
                .description("desc")
                .propertyType(PropertyType.APARTMENT)
                .roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(1)
                .numBeds(1)
                .numBathrooms(BigDecimal.ONE)
                .maxGuests(2)
                .address("1 street")
                .city("Ha Noi")
                .country("Vietnam")
                .latitude(latitude)
                .longitude(longitude)
                .status(status)
                .instantBook(instantBook)
                .build();
        listing.setCancellationPolicyCode("FLEXIBLE");
        ListingPricing pricing = ListingPricing.builder().listing(listing).basePrice(new BigDecimal("100")).build();
        listing.setPricing(pricing);
        listing.getPhotos().add(ListingPhoto.builder().listing(listing).photoUrl("https://x/1.jpg").displayOrder(0).build());
        listing.getPhotos().add(ListingPhoto.builder().listing(listing).photoUrl("https://x/2.jpg").displayOrder(1).build());
        entityManager.persist(listing);
        return listing;
    }

    private Listing persistActive(BigDecimal latitude, BigDecimal longitude, boolean instantBook) {
        return persistListing(latitude, longitude, instantBook, ListingStatus.ACTIVE);
    }

    private Amenity persistAmenity(String name) {
        Amenity amenity = Amenity.builder().name(name).category(AmenityCategory.BASIC).build();
        entityManager.persist(amenity);
        return amenity;
    }

    private void addAmenity(Listing listing, Amenity amenity) {
        ListingAmenity link = ListingAmenity.builder().listing(listing).amenity(amenity).build();
        entityManager.persist(link);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static ListingSearchCriteria criteria(ListingFilterRequest.ListingFilterRequestBuilder builder, int limit) {
        return ListingSearchCriteria.from(builder.limit(limit).build(), limit);
    }

    // ---------------------------------------------------------------- B7 radius / amenities in SQL

    @Test
    void radiusIsFilteredInSqlBeforeTheLimitIsApplied() {
        // 30 far-away listings rank first (instant book), only 3 within 5 km of Hoan Kiem.
        for (int i = 0; i < 30; i++) {
            persistActive(new BigDecimal("20.9500"), new BigDecimal("107.0800"), true); // Ha Long, ~130 km
        }
        List<UUID> near = List.of(
                persistActive(new BigDecimal("21.0300"), new BigDecimal("105.8500"), false).getListingId(),
                persistActive(new BigDecimal("21.0600"), new BigDecimal("105.8542"), false).getListingId(),  // ~3.5 km
                persistActive(new BigDecimal("21.0685"), new BigDecimal("105.8542"), false).getListingId()); // ~4.45 km
        persistActive(new BigDecimal("21.0785"), new BigDecimal("105.8542"), false); // ~5.56 km, outside
        flushAndClear();

        List<UUID> ids = listingRepository.findCandidateIds(criteria(ListingFilterRequest.builder()
                .latitude(HANOI_LAT).longitude(HANOI_LON).radiusKm(5.0), 5));

        assertThat(ids).containsExactlyInAnyOrderElementsOf(near);
    }

    @Test
    void radiusAlsoHandlesLongitudeDistance() {
        UUID inside = persistActive(HANOI_LAT, new BigDecimal("105.8960"), false).getListingId();  // ~4.3 km east
        persistActive(HANOI_LAT, new BigDecimal("105.9100"), false); // ~5.8 km east
        flushAndClear();

        List<UUID> ids = listingRepository.findCandidateIds(criteria(ListingFilterRequest.builder()
                .latitude(HANOI_LAT).longitude(HANOI_LON).radiusKm(5.0), 10));

        assertThat(ids).containsExactly(inside);
    }

    @Test
    void amenitiesAreFilteredInSqlWithContainsAllSemanticsBeforeTheLimit() {
        Amenity wifi = persistAmenity("Wifi");
        Amenity pool = persistAmenity("Pool");
        for (int i = 0; i < 10; i++) {
            Listing wifiOnly = persistActive(HANOI_LAT, HANOI_LON, true);
            addAmenity(wifiOnly, wifi);
        }
        Listing both = persistActive(HANOI_LAT, HANOI_LON, false);
        addAmenity(both, wifi);
        addAmenity(both, pool);
        flushAndClear();

        List<UUID> byIds = listingRepository.findCandidateIds(criteria(ListingFilterRequest.builder()
                .amenityIds(List.of(wifi.getAmenityId(), pool.getAmenityId())), 3));
        List<UUID> byNames = listingRepository.findCandidateIds(criteria(ListingFilterRequest.builder()
                .amenityNames(List.of(" POOL ", "wifi")), 3));

        assertThat(byIds).containsExactly(both.getListingId());
        assertThat(byNames).containsExactly(both.getListingId());
    }

    @Test
    void candidateWindowsAreStableAndDoNotOverlap() {
        List<UUID> all = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            all.add(persistActive(HANOI_LAT, HANOI_LON, false).getListingId());
        }
        flushAndClear();
        ListingSearchCriteria criteria = criteria(ListingFilterRequest.builder(), 3);

        List<UUID> paged = new ArrayList<>();
        paged.addAll(listingRepository.findCandidateIds(criteria, 0, 3));
        paged.addAll(listingRepository.findCandidateIds(criteria, 3, 3));
        paged.addAll(listingRepository.findCandidateIds(criteria, 6, 3));

        assertThat(paged).hasSize(7).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(all);
    }

    // ---------------------------------------------------------------- L-4 soft delete

    @Test
    void softDeletedListingIsInvisibleToLookupsAndPublicQueries() {
        Listing deleted = persistActive(HANOI_LAT, HANOI_LON, false);
        // ACTIVE on purpose: deletedAt alone must hide it, even if the status were not changed.
        deleted.setDeletedAt(LocalDateTime.now());
        Listing visible = persistActive(HANOI_LAT, HANOI_LON, false);
        flushAndClear();
        UUID id = deleted.getListingId();

        assertThat(listingRepository.findById(id)).isEmpty();
        assertThat(listingRepository.existsById(id)).isFalse();
        assertThat(listingRepository.existsByListingIdAndHostId(id, "host-1")).isFalse();
        assertThat(listingRepository.findByListingIdIn(List.of(id, visible.getListingId())))
                .extracting(Listing::getListingId).containsExactly(visible.getListingId());
        assertThat(listingRepository.findByListingIdInAndStatus(List.of(id), ListingStatus.ACTIVE)).isEmpty();
        assertThat(listingRepository.findByStatus(ListingStatus.ACTIVE, PageRequest.of(0, 10)))
                .extracting(Listing::getListingId).containsExactly(visible.getListingId());
        assertThat(listingRepository.findCandidateIds(criteria(ListingFilterRequest.builder(), 10)))
                .containsExactly(visible.getListingId());
        assertThat(listingRepository.findHostListingItems("host-1", PageRequest.of(0, 10)).getTotalElements())
                .isEqualTo(1);
        assertThat(listingRepository.findAdminListingItems(PageRequest.of(0, 10)).getTotalElements()).isEqualTo(1);
        assertThat(listingRepository.searchActiveListings(ListingStatus.ACTIVE, null, null, null))
                .extracting(Listing::getListingId).containsExactly(visible.getListingId());
    }

    @Test
    void softDeletedListingIsExcludedFromNativeHomeQueries() {
        Listing deleted = persistActive(HANOI_LAT, HANOI_LON, false);
        deleted.setDeletedAt(LocalDateTime.now());
        flushAndClear();

        assertThat(listingRepository.findTopActiveDestinations(ListingStatus.ACTIVE.name(), PageRequest.of(0, 6)))
                .isEmpty();
        assertThat(listingRepository.findHomeCardsByDestinations(
                List.of("ha noi|vietnam"), ListingStatus.ACTIVE.name(), 5)).isEmpty();
    }

    // ---------------------------------------------------------------- L-5 / L-6 pagination

    @Test
    void adminSpecificationPageDoesNotPaginateACollectionFetchInMemory() {
        for (int i = 0; i < 5; i++) {
            persistActive(HANOI_LAT, HANOI_LON, false);
        }
        flushAndClear();

        Specification<Listing> spec = (root, query, cb) -> {
            query.distinct(true);
            return cb.equal(root.get("status"), ListingStatus.ACTIVE);
        };
        Page<Listing> page = listingRepository.findAll(spec, PageRequest.of(0, 2, Sort.by("createdAt")));

        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getTotalElements()).isEqualTo(5);
        assertThat(page.getContent().getFirst().getPhotos()).hasSize(2); // batch-fetched lazily
    }

    @Test
    void publicFeedIsPaginatedInTheDatabase() {
        for (int i = 0; i < 5; i++) {
            persistActive(HANOI_LAT, HANOI_LON, false);
        }
        persistListing(HANOI_LAT, HANOI_LON, false, ListingStatus.DRAFT);
        flushAndClear();

        Page<Listing> page = listingRepository.findByStatus(ListingStatus.ACTIVE, PageRequest.of(1, 2));

        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getTotalElements()).isEqualTo(5);
    }

    // ---------------------------------------------------------------- L-3 expiry query

    @Test
    void expiredSuspensionQueryReturnsOnlySuspensionsThatHaveEnded() {
        LocalDateTime now = LocalDateTime.now();
        Listing expired = persistListing(HANOI_LAT, HANOI_LON, false, ListingStatus.SUSPENDED);
        expired.setSuspendedUntil(now.minusMinutes(5));
        Listing running = persistListing(HANOI_LAT, HANOI_LON, false, ListingStatus.SUSPENDED);
        running.setSuspendedUntil(now.plusDays(1));
        Listing notSuspended = persistActive(HANOI_LAT, HANOI_LON, false);
        notSuspended.setSuspendedUntil(now.minusDays(1));
        flushAndClear();

        assertThat(listingRepository.findByStatusAndSuspendedUntilLessThanEqual(ListingStatus.SUSPENDED, now))
                .extracting(Listing::getListingId).containsExactly(expired.getListingId());
    }
}
