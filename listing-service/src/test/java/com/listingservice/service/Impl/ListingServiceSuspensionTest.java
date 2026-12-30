package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.request.ListingSuspensionRequest;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.BlockedHostRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.scheduling.ListingSuspensionExpiryJob;
import com.listingservice.service.IListingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** L-3: unsuspend must not bypass the activation completeness rule; suspendedUntil must be enforced. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListingServiceSuspensionTest {

    @Mock
    private ListingRepository listingRepository;
    @Mock
    private BlockedHostRepository blockedHostRepository;
    @InjectMocks
    private ListingService listingService;

    private static Listing suspended(boolean complete, LocalDateTime until) {
        Set<ListingPhoto> photos = new HashSet<>();
        if (complete) {
            photos.add(ListingPhoto.builder().photoId(UUID.randomUUID()).build());
        }
        return Listing.builder()
                .listingId(UUID.randomUUID())
                .hostId("host-1")
                .status(ListingStatus.SUSPENDED)
                .suspendedUntil(until)
                .photos(photos)
                .pricing(ListingPricing.builder().basePrice(new BigDecimal("100")).build())
                .houseRules(new HouseRules())
                .build();
    }

    private static ListingUnsuspensionRequest request() {
        ListingUnsuspensionRequest request = new ListingUnsuspensionRequest();
        request.setReason("appeal accepted");
        return request;
    }

    @Test
    void unsuspendRestoresACompleteListingToActive() {
        Listing listing = suspended(true, LocalDateTime.now().plusDays(3));
        when(listingRepository.findById(listing.getListingId())).thenReturn(Optional.of(listing));

        listingService.unsuspendListing(listing.getListingId(), request());

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(listing.getSuspendedUntil()).isNull();
        verify(listingRepository).save(listing);
    }

    @Test
    void unsuspendPutsAnIncompleteListingToInactiveInsteadOfActive() {
        Listing listing = suspended(false, LocalDateTime.now().plusDays(3));
        when(listingRepository.findById(listing.getListingId())).thenReturn(Optional.of(listing));

        listingService.unsuspendListing(listing.getListingId(), request());

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.INACTIVE);
        assertThat(listing.getSuspendedUntil()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "INACTIVE", "ACTIVE", "PENDING_APPROVAL"})
    void unsuspendRefusesListingsThatAreNotSuspended(ListingStatus status) {
        Listing listing = suspended(false, null);
        listing.setStatus(status);
        when(listingRepository.findById(listing.getListingId())).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> listingService.unsuspendListing(listing.getListingId(), request()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LISTING_NOT_SUSPENDED);
        assertThat(listing.getStatus()).isEqualTo(status);
        verify(listingRepository, never()).save(any());
    }

    @Test
    void expiredSuspensionsAreLiftedWithTheCompletenessRule() {
        LocalDateTime now = LocalDateTime.now();
        Listing complete = suspended(true, now.minusMinutes(1));
        Listing incomplete = suspended(false, now.minusDays(1));
        when(listingRepository.findByStatusAndSuspendedUntilLessThanEqual(ListingStatus.SUSPENDED, now))
                .thenReturn(List.of(complete, incomplete));

        int lifted = listingService.liftExpiredSuspensions(now);

        assertThat(lifted).isEqualTo(2);
        assertThat(complete.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(incomplete.getStatus()).isEqualTo(ListingStatus.INACTIVE);
        assertThat(complete.getSuspendedUntil()).isNull();
        verify(listingRepository).saveAll(List.of(complete, incomplete));
    }

    @Test
    void expiryJobDelegatesToTheServiceWithTheCurrentTime() {
        IListingService service = mock(IListingService.class);
        LocalDateTime before = LocalDateTime.now();

        new ListingSuspensionExpiryJob(service).liftExpiredSuspensions();

        verify(service).liftExpiredSuspensions(org.mockito.ArgumentMatchers.argThat(
                time -> !time.isBefore(before) && !time.isAfter(LocalDateTime.now())));
    }

    @Test
    void expiryJobSurvivesAServiceFailure() {
        IListingService service = mock(IListingService.class);
        when(service.liftExpiredSuspensions(any())).thenThrow(new IllegalStateException("db down"));

        new ListingSuspensionExpiryJob(service).liftExpiredSuspensions();
    }

    // ---------------------------------------------------------------- LIST-03 / C6

    private LocalDateTime suspend(Listing listing, LocalDateTime until, Boolean overrideExisting) {
        when(listingRepository.findById(listing.getListingId())).thenReturn(Optional.of(listing));
        ListingSuspensionRequest request = new ListingSuspensionRequest();
        request.setReason("penalty");
        request.setSuspendedUntil(until);
        request.setOverrideExisting(overrideExisting);
        listingService.suspendListing(listing.getListingId(), request);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.SUSPENDED);
        return listing.getSuspendedUntil();
    }

    @Test
    void repeatedSuspensionOnlyExtendsUnlessItOverrides() {
        LocalDateTime week = LocalDateTime.now().plusDays(7);
        LocalDateTime quarter = LocalDateTime.now().plusDays(90);

        assertThat(suspend(suspended(true, null), week, null)).isNull();
        assertThat(suspend(suspended(true, quarter), week, false)).isEqualTo(quarter);
        assertThat(suspend(suspended(true, week), quarter, null)).isEqualTo(quarter);
        assertThat(suspend(suspended(true, week), null, null)).isNull();
        assertThat(suspend(suspended(true, null), week, true)).isEqualTo(week);
        assertThat(suspend(suspended(true, quarter), week, true)).isEqualTo(week);
    }

    @Test
    void firstSuspensionUsesTheRequestedEndDate() {
        Listing listing = suspended(true, null);
        listing.setStatus(ListingStatus.ACTIVE);
        LocalDateTime week = LocalDateTime.now().plusDays(7);

        assertThat(suspend(listing, week, null)).isEqualTo(week);
    }

    // ---------------------------------------------------------------- LIST-08

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "INACTIVE", "ACTIVE", "PENDING_APPROVAL"})
    void expiryRestoresTheStatusTheListingHadBefore(ListingStatus before) {
        Listing listing = suspended(true, null);
        listing.setStatus(before);
        suspend(listing, LocalDateTime.now().plusDays(7), null);
        suspend(listing, LocalDateTime.now().plusDays(9), null); // must not record SUSPENDED as "before"
        LocalDateTime later = LocalDateTime.now().plusDays(10);
        when(listingRepository.findByStatusAndSuspendedUntilLessThanEqual(ListingStatus.SUSPENDED, later))
                .thenReturn(List.of(listing));

        listingService.liftExpiredSuspensions(later);

        assertThat(listing.getStatus()).isEqualTo(before);
        assertThat(listing.getStatusBeforeSuspension()).isNull();
    }
}
