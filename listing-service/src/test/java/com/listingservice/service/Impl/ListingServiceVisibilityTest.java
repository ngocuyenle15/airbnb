package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.response.ListingResponse;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.mapper.IListingMapper;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.AvailabilityClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
class ListingServiceVisibilityTest {

    @Mock
    private ListingRepository listingRepository;

    @Mock
    private IListingMapper listingMapper;

    @Mock
    private HostProfileClient hostProfileClient;

    @Mock
    private AvailabilityClient availabilityClient;

    @InjectMocks
    private ListingService listingService;

    @Test
    void rejectsInactiveListingForAnonymousRequester() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .hostId("host-1")
                .status(ListingStatus.DRAFT)
                .build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> listingService.getListingById(listingId, null, false))
                .isInstanceOf(AppException.class);
    }

    @Test
    void allowsInactiveListingForItsOwner() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .hostId("host-1")
                .status(ListingStatus.DRAFT)
                .build();
        ListingResponse response = ListingResponse.builder().listingId(listingId).build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(listingMapper.toResponse(listing)).thenReturn(response);

        assertThat(listingService.getListingById(listingId, "host-1", false)).isSameAs(response);
    }

    @Test
    void hidesExactLocationFromPublicRequesters() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .hostId("host-1")
                .status(ListingStatus.ACTIVE)
                .build();
        ListingResponse response = ListingResponse.builder()
                .listingId(listingId)
                .address("12 Private Street")
                .city("Da Nang")
                .state("Hai Chau")
                .country("Vietnam")
                .postalCode("550000")
                .latitude(new BigDecimal("16.04707900"))
                .longitude(new BigDecimal("108.20623000"))
                .build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(listingMapper.toResponse(listing)).thenReturn(response);

        ListingResponse result = listingService.getListingById(listingId, null, false);

        assertThat(result.getAddress()).isEqualTo("Da Nang, Hai Chau, Vietnam");
        assertThat(result.getPostalCode()).isNull();
        assertThat(result.getLatitude()).isEqualByComparingTo("16.05");
        assertThat(result.getLongitude()).isEqualByComparingTo("108.21");
    }

    @Test
    void publicListingCollectionLoadsOnlyActiveListingsOneBoundedPage() {
        when(listingRepository.findByStatus(eq(ListingStatus.ACTIVE), any(Pageable.class))).thenReturn(Page.empty());

        assertThat(listingService.getAllListings(0, 10_000)).isEmpty();
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findByStatus(eq(ListingStatus.ACTIVE), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(ListingService.MAX_PUBLIC_PAGE_SIZE);
    }

    @Test
    void publicListingCollectionDefaultsInvalidPageArguments() {
        when(listingRepository.findByStatus(eq(ListingStatus.ACTIVE), any(Pageable.class))).thenReturn(Page.empty());

        listingService.getAllListings(-3, 0);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(listingRepository).findByStatus(eq(ListingStatus.ACTIVE), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(ListingService.DEFAULT_PUBLIC_PAGE_SIZE);
    }

    @Test
    void refusesToDeleteAListingWithActiveBookings() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder().listingId(listingId).status(ListingStatus.ACTIVE).build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(availabilityClient.hasActiveBookings(listingId)).thenReturn(true);

        assertThatThrownBy(() -> listingService.deleteListing(listingId))
                .isInstanceOf(AppException.class);
        verify(listingRepository, never()).deleteById(listingId);
        verify(listingRepository, never()).save(any());
        assertThat(listing.getDeletedAt()).isNull();
    }

    @Test
    void deleteIsASoftDeleteThatHidesAndDeactivatesTheListing() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder().listingId(listingId).status(ListingStatus.ACTIVE).build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(availabilityClient.hasActiveBookings(listingId)).thenReturn(false);

        listingService.deleteListing(listingId);

        assertThat(listing.getDeletedAt()).isNotNull();
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.INACTIVE);
        verify(listingRepository).save(listing);
        verify(listingRepository, never()).deleteById(any());
        verify(listingRepository, never()).delete(any(Listing.class));
    }

    @Test
    void deletingAnUnknownOrAlreadyDeletedListingIsNotFound() {
        UUID listingId = UUID.randomUUID();
        when(listingRepository.findById(listingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listingService.deleteListing(listingId))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.listingservice.exception.ErrorCode.LISTING_NOT_FOUND);
    }

    @Test
    void refusesToActivateAnIncompleteListing() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .status(ListingStatus.DRAFT)
                .build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> listingService.activateListing(listingId))
                .isInstanceOf(AppException.class);
        verify(listingRepository, never()).save(listing);
    }

    @Test
    void activatesACompleteListing() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .status(ListingStatus.DRAFT)
                .pricing(ListingPricing.builder().basePrice(BigDecimal.valueOf(150)).build())
                .photos(new HashSet<>(List.of(ListingPhoto.builder().photoUrl("https://example.com/photo.jpg").build())))
                .houseRules(HouseRules.builder().build())
                .build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));

        listingService.activateListing(listingId);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        verify(listingRepository).save(listing);
    }
}
