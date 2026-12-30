package com.listingservice.search;

import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.dto.request.ListingFilterRequest;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Every filter of the advanced search. All of them except availability (owned by booking-service)
 * are evaluated in SQL, so {@code limit} is a page size applied AFTER filtering, never before.
 */
public record ListingSearchCriteria(
        String keyword,
        String city,
        String state,
        String country,
        Integer guests,
        Integer minBedrooms,
        Integer minBeds,
        BigDecimal minBathrooms,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        List<PropertyType> propertyTypes,
        List<RoomType> roomTypes,
        Boolean instantBook,
        Boolean petsAllowed,
        String cancellationPolicyCode,
        LocalDate checkIn,
        LocalDate checkOut,
        Double latitude,
        Double longitude,
        Double radiusKm,
        List<UUID> amenityIds,
        List<String> amenityNames,
        ListingSearchSort sort,
        int limit
) {
    /** Distances use coordinates rounded to 2 decimals (up to ~0.8 km off), so smaller radii are meaningless. */
    public static final double MIN_RADIUS_KM = 1.0;

    public static double atLeastMinRadius(double radiusKm) {
        return Math.max(radiusKm, MIN_RADIUS_KM);
    }

    public static ListingSearchCriteria from(ListingFilterRequest request, int limit) {
        ListingFilterRequest source = request != null ? request : new ListingFilterRequest();
        boolean hasCoordinates = source.getLatitude() != null && source.getLongitude() != null;

        return new ListingSearchCriteria(
                normalizeText(source.getKeyword()),
                normalizeCompactText(source.getCity()),
                normalizeCompactText(source.getState()),
                normalizeText(source.getCountry()),
                source.getGuests(),
                source.getMinBedrooms(),
                source.getMinBeds(),
                source.getMinBathrooms(),
                source.getMinPrice(),
                source.getMaxPrice(),
                nonNullValues(source.getPropertyTypes()),
                nonNullValues(source.getRoomTypes()),
                source.getInstantBook(),
                source.getPetsAllowed(),
                normalizeText(source.getCancellationPolicyCode()),
                source.getCheckIn(),
                source.getCheckOut(),
                hasCoordinates ? source.getLatitude().doubleValue() : null,
                hasCoordinates ? source.getLongitude().doubleValue() : null,
                hasCoordinates && source.getRadiusKm() != null ? atLeastMinRadius(source.getRadiusKm()) : null,
                nonNullValues(source.getAmenityIds()).stream().distinct().toList(),
                normalizeAmenityNames(source.getAmenityNames()),
                ListingSearchSort.from(source.getSortBy()),
                limit
        );
    }

    public boolean hasPriceFilter() {
        return minPrice != null || maxPrice != null;
    }

    public boolean hasRadiusFilter() {
        return latitude != null && longitude != null && radiusKm != null;
    }

    public boolean sortsByPrice() {
        return sort == ListingSearchSort.PRICE_ASC || sort == ListingSearchSort.PRICE_DESC;
    }

    /** Amenity names are matched case-insensitively on the trimmed name (same rule as before the SQL move). */
    public static String normalizeAmenityName(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static List<String> normalizeAmenityNames(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .map(ListingSearchCriteria::normalizeAmenityName)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private static String normalizeText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String normalizeCompactText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        String normalized = Normalizer.normalize(value.trim().toLowerCase(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D');
        return normalized.replaceAll("\\s+", "");
    }

    private static <T> List<T> nonNullValues(List<T> values) {
        if (values == null) {
            return List.of();
        }

        return values.stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
