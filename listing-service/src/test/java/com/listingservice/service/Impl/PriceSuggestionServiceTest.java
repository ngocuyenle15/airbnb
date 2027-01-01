package com.listingservice.service.Impl;

import com.listingservice.constant.AmenityCategory;
import com.listingservice.constant.RoomType;
import com.listingservice.dto.request.ListingPriceSuggestionRequest;
import com.listingservice.dto.request.PricePredictionModelRequest;
import com.listingservice.dto.request.PriceSuggestionDraftRequest;
import com.listingservice.dto.response.CompositeListingResponse;
import com.listingservice.dto.response.PriceSuggestionResponse;
import com.listingservice.entity.Amenity;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingAmenity;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.AmenityRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.PricePredictionClient;
import com.listingservice.service.RatingClient;
import com.listingservice.service.pricing.AmenityFeatureMapper;
import com.listingservice.service.pricing.LocationFeatureResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PriceSuggestionServiceTest {

    @Mock
    private ListingRepository listingRepository;
    @Mock
    private AmenityRepository amenityRepository;
    @Mock
    private HostProfileClient hostProfileClient;
    @Mock
    private RatingClient ratingClient;
    @Mock
    private PricePredictionClient pricePredictionClient;

    private PriceSuggestionService service;

    @BeforeEach
    void setUp() {
        service = new PriceSuggestionService(
                listingRepository,
                amenityRepository,
                hostProfileClient,
                ratingClient,
                new AmenityFeatureMapper(),
                new LocationFeatureResolver(),
                pricePredictionClient
        );
    }

    @Test
    void suggestForDraftSetsZeroReviewsAndNullRating() {
        CompositeListingResponse.HostProfileData hostProfile = new CompositeListingResponse.HostProfileData();
        hostProfile.setSuperHost(true);
        when(hostProfileClient.getHostProfile("host-1")).thenReturn(hostProfile);
        when(amenityRepository.findByNameIgnoreCase("Balcony")).thenReturn(
                Optional.of(Amenity.builder().code("BALCONY").name("Balcony").category(AmenityCategory.FACILITIES).build())
        );
        when(amenityRepository.findByNameIgnoreCase("Elevator")).thenReturn(
                Optional.of(Amenity.builder().code("ELEVATOR").name("Elevator").category(AmenityCategory.FACILITIES).build())
        );
        when(pricePredictionClient.predict(any())).thenReturn(
                PriceSuggestionResponse.builder()
                        .predictedPrice(BigDecimal.valueOf(1_420_000))
                        .suggestedPrice(BigDecimal.valueOf(1_420_000))
                        .minPrice(BigDecimal.valueOf(1_140_000))
                        .maxPrice(BigDecimal.valueOf(1_700_000))
                        .currency("VND")
                        .modelVersion("2.0.0")
                        .build()
        );

        PriceSuggestionDraftRequest req = PriceSuggestionDraftRequest.builder()
                .roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(2)
                .numBeds(2)
                .numBathrooms(BigDecimal.valueOf(2.0))
                .maxGuests(4)
                .latitude(BigDecimal.valueOf(10.7769))
                .longitude(BigDecimal.valueOf(106.7009))
                .address("123 Đồng Khởi, Quận 1")
                .city("Hồ Chí Minh")
                .amenityNames(List.of("Balcony", "Elevator"))
                .build();

        PriceSuggestionResponse res = service.suggestForDraft(req, "host-1");

        assertThat(res.getSuggestedPrice()).isEqualByComparingTo("1420000");

        ArgumentCaptor<PricePredictionModelRequest> captor = ArgumentCaptor.forClass(PricePredictionModelRequest.class);
        verify(pricePredictionClient).predict(captor.capture());
        PricePredictionModelRequest sent = captor.getValue();
        assertThat(sent.roomType()).isEqualTo("Entire home/apt");
        assertThat(sent.searchArea()).isEqualTo(LocationFeatureResolver.DISTRICT_1);
        assertThat(sent.numberOfReviews()).isZero();
        assertThat(sent.reviewScoresRating()).isNull();
        assertThat(sent.hostIsSuperhost()).isTrue();
        assertThat(sent.hasBalcony()).isTrue();
        assertThat(sent.hasElevator()).isTrue();
    }

    @Test
    void suggestForListingConvertsZeroReviewRatingToNull() {
        UUID listingId = UUID.randomUUID();
        Amenity tv = Amenity.builder().code("TV").name("TV").category(AmenityCategory.BASIC).build();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .hostId("host-2")
                .roomType(RoomType.PRIVATE_ROOM)
                .numBedrooms(1)
                .numBeds(1)
                .numBathrooms(BigDecimal.ONE)
                .maxGuests(2)
                .address("50 Điện Biên Phủ, Bình Thạnh")
                .city("Hồ Chí Minh")
                .latitude(BigDecimal.valueOf(10.8038))
                .longitude(BigDecimal.valueOf(106.7091))
                .listingAmenities(Set.of(ListingAmenity.builder().amenity(tv).build()))
                .build();

        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        CompositeListingResponse.HostProfileData hostProfile = new CompositeListingResponse.HostProfileData();
        hostProfile.setSuperHost(false);
        when(hostProfileClient.getHostProfile("host-2")).thenReturn(hostProfile);
        // Simulates RatingClient returning 0.00 when reviewCount == 0
        when(ratingClient.getListingRatingSummary(listingId))
                .thenReturn(new RatingClient.ListingRatingSummary(BigDecimal.ZERO, 0L));
        when(pricePredictionClient.predict(any())).thenReturn(
                PriceSuggestionResponse.builder()
                        .suggestedPrice(BigDecimal.valueOf(750_000))
                        .currency("VND")
                        .build()
        );

        service.suggestForListing(listingId, null);

        ArgumentCaptor<PricePredictionModelRequest> captor = ArgumentCaptor.forClass(PricePredictionModelRequest.class);
        verify(pricePredictionClient).predict(captor.capture());
        PricePredictionModelRequest sent = captor.getValue();
        assertThat(sent.roomType()).isEqualTo("Private room");
        assertThat(sent.searchArea()).isEqualTo(LocationFeatureResolver.BINH_THANH);
        assertThat(sent.numberOfReviews()).isZero();
        assertThat(sent.reviewScoresRating()).isNull();
        assertThat(sent.hasTv()).isTrue();
    }

    @Test
    void suggestForListingPropagatesServiceUnavailableGracefully() {
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder()
                .listingId(listingId)
                .hostId("host-3")
                .roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(1)
                .numBeds(1)
                .numBathrooms(BigDecimal.ONE)
                .maxGuests(2)
                .address("Quận 3")
                .city("Hồ Chí Minh")
                .latitude(BigDecimal.valueOf(10.7844))
                .longitude(BigDecimal.valueOf(106.6844))
                .build();

        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(hostProfileClient.getHostProfile("host-3")).thenReturn(new CompositeListingResponse.HostProfileData());
        when(ratingClient.getListingRatingSummary(listingId))
                .thenReturn(new RatingClient.ListingRatingSummary(BigDecimal.valueOf(4.8), 10L));
        when(pricePredictionClient.predict(any())).thenThrow(new AppException(ErrorCode.PRICE_PREDICTION_UNAVAILABLE));

        assertThatThrownBy(() -> service.suggestForListing(listingId, ListingPriceSuggestionRequest.builder().numBedrooms(2).build()))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorCode())
                .isEqualTo(ErrorCode.PRICE_PREDICTION_UNAVAILABLE);
    }
}
