package com.listingservice.dto.request;

import lombok.Builder;

@Builder
public record PricePredictionModelRequest(
        String roomType,
        String searchArea,
        double latitude,
        double longitude,
        int accommodates,
        int bedrooms,
        int beds,
        double bathrooms,
        Double reviewScoresRating,
        long numberOfReviews,
        boolean hostIsSuperhost,
        boolean hasKitchen,
        boolean hasPool,
        boolean hasParking,
        boolean hasWasher,
        boolean hasTv,
        boolean hasWorkspace,
        boolean hasElevator,
        boolean hasGym,
        boolean hasBalcony,
        boolean hasBbq
) {
}
