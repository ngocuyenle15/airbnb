package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.dto.request.ListingSuspensionRequest;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.BlockedHostRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.AvailabilityClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** LIST-04 (@Version) and C12 (host block) with real, separately committed transactions on H2. */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:listingconcurrency;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ListingConcurrencyAndHostBlockTest {

    private static final String HOST = "host-1";

    @Autowired
    private ListingRepository listingRepository;
    @Autowired
    private BlockedHostRepository blockedHostRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final AvailabilityClient availabilityClient = mock(AvailabilityClient.class);
    private ListingService service;
    private TransactionTemplate newTx;

    @BeforeEach
    void setUp() {
        // Not a Spring proxy: @Transactional is replaced by newTx.
        service = new ListingService(listingRepository, null, null, null, null, null,
                availabilityClient, null, null, blockedHostRepository);
        newTx = new TransactionTemplate(transactionManager);
        newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @AfterEach
    void cleanUp() {
        listingRepository.deleteAll();
        blockedHostRepository.deleteAll();
    }

    private void tx(Runnable action) {
        newTx.executeWithoutResult(status -> action.run());
    }

    private UUID persist(ListingStatus status) {
        Listing listing = Listing.builder()
                .hostId(HOST).title("t").description("d")
                .propertyType(PropertyType.APARTMENT).roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(1).numBeds(1).numBathrooms(BigDecimal.ONE).maxGuests(2)
                .address("a").city("Ha Noi").country("Vietnam")
                .latitude(BigDecimal.TEN).longitude(BigDecimal.TEN)
                .status(status)
                .build();
        listing.setPricing(ListingPricing.builder().listing(listing).basePrice(new BigDecimal("100")).build());
        listing.setHouseRules(HouseRules.builder().listing(listing)
                .checkInFrom(LocalTime.of(14, 0)).checkInTo(LocalTime.of(20, 0)).checkOutTime(LocalTime.NOON).build());
        listing.getPhotos().add(ListingPhoto.builder().listing(listing).photoUrl("u").displayOrder(0).build());
        return listingRepository.saveAndFlush(listing).getListingId();
    }

    private Listing load(UUID id) {
        return listingRepository.findById(id).orElseThrow();
    }

    private void suspend(UUID id, LocalDateTime until) {
        ListingSuspensionRequest request = new ListingSuspensionRequest();
        request.setReason("r");
        request.setSuspendedUntil(until);
        tx(() -> service.suspendListing(id, request));
    }

    private void unsuspend(UUID id) {
        ListingUnsuspensionRequest request = new ListingUnsuspensionRequest();
        request.setReason("r");
        tx(() -> service.unsuspendListing(id, request));
    }

    private void block(boolean blocked) {
        tx(() -> service.setHostBlocked(HOST, blocked));
    }

    // ---------------------------------------------------------------- LIST-04

    @Test
    void aSuspensionCommittedDuringDeactivateIsNotOverwritten() {
        UUID id = persist(ListingStatus.ACTIVE);
        when(availabilityClient.hasActiveBookings(id)).thenAnswer(call -> {
            suspend(id, null); // the admin commits while the host request waits for booking-service
            return false;
        });

        assertThatThrownBy(() -> tx(() -> service.deactivateListing(id)))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.SUSPENDED);
    }

    @Test
    void rowsThatExistedBeforeTheVersionColumnCanStillBeUpdated() throws Exception {
        UUID id = persist(ListingStatus.ACTIVE);
        // What ddl-auto=update executes on a populated table that lacks the column.
        String definition = Listing.class.getDeclaredField("version")
                .getAnnotation(jakarta.persistence.Column.class).columnDefinition();
        jdbcTemplate.execute("alter table listings drop column version");
        jdbcTemplate.execute("alter table listings add column version " + definition + " not null");
        jdbcTemplate.execute("update listings set status_before_suspension = null, hidden_by_host_block = null");

        suspend(id, null);
        unsuspend(id);

        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(load(id).getVersion()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- C12

    @Test
    void blockHidesOnlyActiveListingsAndUnblockRestoresOnlyThose() {
        UUID active = persist(ListingStatus.ACTIVE);
        UUID inactive = persist(ListingStatus.INACTIVE);
        UUID draft = persist(ListingStatus.DRAFT);
        UUID moderated = persist(ListingStatus.ACTIVE);
        suspend(moderated, null);

        block(true);
        block(true);

        assertThat(load(active).getStatus()).isEqualTo(ListingStatus.SUSPENDED);
        assertThat(load(inactive).getStatus()).isEqualTo(ListingStatus.INACTIVE);
        assertThat(load(draft).getStatus()).isEqualTo(ListingStatus.DRAFT);
        for (UUID id : new UUID[]{inactive, draft}) {
            assertThatThrownBy(() -> tx(() -> service.activateListing(id)))
                    .extracting("errorCode").isEqualTo(ErrorCode.LISTING_HOST_BLOCKED);
        }
        assertThatThrownBy(() -> tx(() -> service.activateListing(active)))
                .extracting("errorCode").isEqualTo(ErrorCode.LISTING_STATUS_LOCKED);
        assertThatThrownBy(() -> unsuspend(active))
                .extracting("errorCode").isEqualTo(ErrorCode.LISTING_HOST_BLOCKED);

        block(false);
        block(false);

        assertThat(load(active).getStatus()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(load(inactive).getStatus()).isEqualTo(ListingStatus.INACTIVE);
        assertThat(load(draft).getStatus()).isEqualTo(ListingStatus.DRAFT);
        assertThat(load(moderated).getStatus()).isEqualTo(ListingStatus.SUSPENDED);
        tx(() -> service.activateListing(inactive));
        assertThat(load(inactive).getStatus()).isEqualTo(ListingStatus.ACTIVE);
    }

    @Test
    void anExpiredSuspensionDoesNotReopenAListingOfABlockedHost() {
        UUID id = persist(ListingStatus.ACTIVE);
        LocalDateTime week = LocalDateTime.now().plusDays(7);
        suspend(id, week);
        block(true);

        tx(() -> service.liftExpiredSuspensions(week.plusDays(1)));
        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.SUSPENDED);
        assertThat(load(id).getSuspendedUntil()).isNull();

        block(false);
        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.ACTIVE);
    }

    @Test
    void aSuspensionAppliedWhileBlockedSurvivesTheUnblock() {
        UUID id = persist(ListingStatus.ACTIVE);
        block(true);
        LocalDateTime week = LocalDateTime.now().plusDays(7).withNano(0);
        suspend(id, week);

        block(false);
        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.SUSPENDED);
        assertThat(load(id).getSuspendedUntil()).isEqualTo(week); // not swallowed by "indefinite wins"

        unsuspend(id);
        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.ACTIVE);
    }

    @Test
    void activateRacingWithTheBlockFailsInsteadOfLeavingAPublicListing() {
        UUID id = persist(ListingStatus.INACTIVE);

        assertThatThrownBy(() -> tx(() -> {
            service.activateListing(id); // still sees the host as not blocked
            block(true);                 // commits first, listing still INACTIVE for it
        })).isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(load(id).getStatus()).isEqualTo(ListingStatus.INACTIVE);
        assertThat(blockedHostRepository.existsById(HOST)).isTrue();
    }
}
