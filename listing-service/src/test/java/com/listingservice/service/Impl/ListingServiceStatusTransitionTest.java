package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.BlockedHostRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.AvailabilityClient;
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
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Review finding (3.2): a suspended host could reopen the listing with PATCH /activate,
 * or via the two-step bypass deactivate (SUSPENDED -> INACTIVE) then activate.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListingServiceStatusTransitionTest {

    @Mock
    private ListingRepository listingRepository;
    @Mock
    private BlockedHostRepository blockedHostRepository;
    @Mock
    private AvailabilityClient availabilityClient;
    @InjectMocks
    private ListingService listingService;

    private Listing completeListing(ListingStatus status) {
        Set<ListingPhoto> photos = new HashSet<>();
        photos.add(ListingPhoto.builder().photoId(UUID.randomUUID()).build());
        Listing listing = Listing.builder()
                .listingId(UUID.randomUUID())
                .hostId("host-1")
                .status(status)
                .photos(photos)
                .pricing(ListingPricing.builder().basePrice(new BigDecimal("100")).build())
                .houseRules(new HouseRules())
                .build();
        when(listingRepository.findById(listing.getListingId())).thenReturn(Optional.of(listing));
        return listing;
    }

    private static void assertLocked(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LISTING_STATUS_LOCKED);
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"SUSPENDED", "PENDING_APPROVAL"})
    void activateIsRejectedForLockedStatuses(ListingStatus status) {
        Listing listing = completeListing(status);
        assertLocked(() -> listingService.activateListing(listing.getListingId()));
        assertThat(listing.getStatus()).isEqualTo(status);
        verify(listingRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"SUSPENDED", "PENDING_APPROVAL"})
    void deactivateIsRejectedForLockedStatuses(ListingStatus status) {
        Listing listing = completeListing(status);
        assertLocked(() -> listingService.deactivateListing(listing.getListingId()));
        assertThat(listing.getStatus()).isEqualTo(status);
        verify(listingRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "INACTIVE", "ACTIVE"})
    void activateStillWorksForHostOwnedStatuses(ListingStatus status) {
        Listing listing = completeListing(status);
        listingService.activateListing(listing.getListingId());
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
    }

    @Test
    void deactivateStillWorksForActiveListing() {
        Listing listing = completeListing(ListingStatus.ACTIVE);
        when(availabilityClient.hasActiveBookings(listing.getListingId())).thenReturn(false);
        listingService.deactivateListing(listing.getListingId());
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.INACTIVE);
    }

    @Test
    void listingOfABlockedHostCannotBeActivated() {
        Listing listing = completeListing(ListingStatus.INACTIVE);
        when(blockedHostRepository.existsById("host-1")).thenReturn(true);

        assertThatThrownBy(() -> listingService.activateListing(listing.getListingId()))
                .extracting("errorCode").isEqualTo(ErrorCode.LISTING_HOST_BLOCKED);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.INACTIVE);
    }
}
