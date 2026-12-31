package com.listingservice.service.Impl;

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
import com.listingservice.service.IPriceSuggestionService;
import com.listingservice.service.PricePredictionClient;
import com.listingservice.service.RatingClient;
import com.listingservice.service.pricing.AmenityFeatureMapper;
import com.listingservice.service.pricing.LocationFeatureResolver;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class PriceSuggestionService implements IPriceSuggestionService {

    ListingRepository listingRepository;
    AmenityRepository amenityRepository;
    HostProfileClient hostProfileClient;
    RatingClient ratingClient;
    AmenityFeatureMapper amenityFeatureMapper;
    LocationFeatureResolver locationFeatureResolver;
    PricePredictionClient pricePredictionClient;

    @Override
    @Transactional(readOnly = true)
    public PriceSuggestionResponse suggestForDraft(PriceSuggestionDraftRequest request, String hostId) {
        boolean isSuperhost = resolveSuperhost(hostId);
        AmenityFeatureMapper.AmenityFlags flags = resolveAmenityFlags(
                request.getAmenityIds(),
                request.getAmenityNames(),
                List.of()
        );

        double lat = request.getLatitude().doubleValue();
        double lon = request.getLongitude().doubleValue();
        String searchArea = locationFeatureResolver.resolveSearchArea(
                request.getAddress(), request.getCity(), request.getState(), lat, lon
        );

        PricePredictionModelRequest modelRequest = PricePredictionModelRequest.builder()
                .roomType(toModelRoomType(request.getRoomType()))
                .searchArea(searchArea)
                .latitude(lat)
                .longitude(lon)
                .accommodates(request.getMaxGuests())
                .bedrooms(request.getNumBedrooms())
                .beds(request.getNumBeds())
                .bathrooms(request.getNumBathrooms().doubleValue())
                .reviewScoresRating(null)
                .numberOfReviews(0L)
                .hostIsSuperhost(isSuperhost)
                .hasKitchen(flags.hasKitchen())
                .hasPool(flags.hasPool())
                .hasParking(flags.hasParking())
                .hasWasher(flags.hasWasher())
                .hasTv(flags.hasTv())
                .hasWorkspace(flags.hasWorkspace())
                .hasElevator(flags.hasElevator())
                .hasGym(flags.hasGym())
                .hasBalcony(flags.hasBalcony())
                .hasBbq(flags.hasBbq())
                .build();

        PriceSuggestionResponse response = pricePredictionClient.predict(modelRequest);
        if (response.getWarnings() == null) {
            response.setWarnings(List.of());
        }
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public PriceSuggestionResponse suggestForListing(UUID listingId, ListingPriceSuggestionRequest overrides) {
        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));

        RoomType roomType = firstNonNull(overrides != null ? overrides.getRoomType() : null, listing.getRoomType());
        Integer bedrooms = firstNonNull(overrides != null ? overrides.getNumBedrooms() : null, listing.getNumBedrooms());
        Integer beds = firstNonNull(overrides != null ? overrides.getNumBeds() : null, listing.getNumBeds());
        BigDecimal bathrooms = firstNonNull(overrides != null ? overrides.getNumBathrooms() : null, listing.getNumBathrooms());
        Integer maxGuests = firstNonNull(overrides != null ? overrides.getMaxGuests() : null, listing.getMaxGuests());
        BigDecimal latitude = firstNonNull(overrides != null ? overrides.getLatitude() : null, listing.getLatitude());
        BigDecimal longitude = firstNonNull(overrides != null ? overrides.getLongitude() : null, listing.getLongitude());
        String address = firstNonNull(overrides != null ? overrides.getAddress() : null, listing.getAddress());
        String city = firstNonNull(overrides != null ? overrides.getCity() : null, listing.getCity());
        String state = firstNonNull(overrides != null ? overrides.getState() : null, listing.getState());

        List<Amenity> persistedAmenities = listing.getListingAmenities() == null
                ? List.of()
                : listing.getListingAmenities().stream()
                        .map(ListingAmenity::getAmenity)
                        .toList();

        AmenityFeatureMapper.AmenityFlags flags = resolveAmenityFlags(
                overrides != null ? overrides.getAmenityIds() : null,
                overrides != null ? overrides.getAmenityNames() : null,
                persistedAmenities
        );

        boolean isSuperhost = resolveSuperhost(listing.getHostId());
        RatingClient.ListingRatingSummary ratingSummary = ratingClient.getListingRatingSummary(listingId);

        long reviewCount = ratingSummary != null && ratingSummary.getReviewCount() != null
                ? Math.max(0L, ratingSummary.getReviewCount())
                : 0L;
        // Never send 0.0 rating when there are no reviews — model imputer expects null/NaN.
        Double reviewRating = null;
        if (reviewCount > 0 && ratingSummary.getOverallRating() != null
                && ratingSummary.getOverallRating().compareTo(BigDecimal.ZERO) > 0) {
            reviewRating = ratingSummary.getOverallRating().doubleValue();
        }

        double lat = latitude.doubleValue();
        double lon = longitude.doubleValue();
        String searchArea = locationFeatureResolver.resolveSearchArea(address, city, state, lat, lon);

        PricePredictionModelRequest modelRequest = PricePredictionModelRequest.builder()
                .roomType(toModelRoomType(roomType))
                .searchArea(searchArea)
                .latitude(lat)
                .longitude(lon)
                .accommodates(maxGuests)
                .bedrooms(bedrooms)
                .beds(beds)
                .bathrooms(bathrooms.doubleValue())
                .reviewScoresRating(reviewRating)
                .numberOfReviews(reviewCount)
                .hostIsSuperhost(isSuperhost)
                .hasKitchen(flags.hasKitchen())
                .hasPool(flags.hasPool())
                .hasParking(flags.hasParking())
                .hasWasher(flags.hasWasher())
                .hasTv(flags.hasTv())
                .hasWorkspace(flags.hasWorkspace())
                .hasElevator(flags.hasElevator())
                .hasGym(flags.hasGym())
                .hasBalcony(flags.hasBalcony())
                .hasBbq(flags.hasBbq())
                .build();

        PriceSuggestionResponse response = pricePredictionClient.predict(modelRequest);
        if (response.getWarnings() == null) {
            response.setWarnings(List.of());
        }
        return response;
    }

    private AmenityFeatureMapper.AmenityFlags resolveAmenityFlags(
            List<UUID> overrideIds,
            List<String> overrideNames,
            List<Amenity> fallbackAmenities) {
        if (overrideIds != null) {
            List<Amenity> resolved = overrideIds.isEmpty()
                    ? List.of()
                    : amenityRepository.findAllById(overrideIds);
            return amenityFeatureMapper.fromAmenities(resolved);
        }

        if (overrideNames != null) {
            List<Amenity> matchedEntities = new ArrayList<>();
            List<String> unmatchedNames = new ArrayList<>();
            for (String name : overrideNames) {
                if (name == null || name.isBlank()) {
                    continue;
                }
                amenityRepository.findByNameIgnoreCase(name.trim())
                        .ifPresentOrElse(matchedEntities::add, () -> unmatchedNames.add(name));
            }
            AmenityFeatureMapper.AmenityFlags fromEntities = amenityFeatureMapper.fromAmenities(matchedEntities);
            AmenityFeatureMapper.AmenityFlags fromRaw = amenityFeatureMapper.fromNames(unmatchedNames);
            return mergeFlags(fromEntities, fromRaw);
        }

        return amenityFeatureMapper.fromAmenities(fallbackAmenities);
    }

    private AmenityFeatureMapper.AmenityFlags mergeFlags(
            AmenityFeatureMapper.AmenityFlags a,
            AmenityFeatureMapper.AmenityFlags b) {
        return new AmenityFeatureMapper.AmenityFlags(
                a.hasKitchen() || b.hasKitchen(),
                a.hasPool() || b.hasPool(),
                a.hasParking() || b.hasParking(),
                a.hasWasher() || b.hasWasher(),
                a.hasTv() || b.hasTv(),
                a.hasWorkspace() || b.hasWorkspace(),
                a.hasElevator() || b.hasElevator(),
                a.hasGym() || b.hasGym(),
                a.hasBalcony() || b.hasBalcony(),
                a.hasBbq() || b.hasBbq()
        );
    }

    private boolean resolveSuperhost(String hostId) {
        CompositeListingResponse.HostProfileData profile = hostProfileClient.getHostProfile(hostId);
        return profile != null && Boolean.TRUE.equals(profile.getSuperHost());
    }

    private String toModelRoomType(RoomType roomType) {
        return switch (roomType) {
            case ENTIRE_PLACE -> "Entire home/apt";
            case PRIVATE_ROOM -> "Private room";
        };
    }

    private <T> T firstNonNull(T primary, T fallback) {
        return primary != null ? primary : fallback;
    }
}
