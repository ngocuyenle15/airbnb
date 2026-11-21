package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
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
                .suspensionReason("penalty")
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
        assertThat(listing.getSuspensionReason()).isNull();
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
}
