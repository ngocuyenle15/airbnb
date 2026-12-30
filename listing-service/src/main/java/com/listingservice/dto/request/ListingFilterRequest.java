package com.listingservice.dto.request;

import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.service.pricing.StayPriceCalculator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ListingFilterRequest {

    @Size(max = 120, message = "KEYWORD_TOO_LONG")
    String keyword;

    @Size(max = 100, message = "CITY_TOO_LONG")
    String city;

    @Size(max = 100, message = "STATE_TOO_LONG")
    String state;

    @Size(max = 100, message = "COUNTRY_TOO_LONG")
    String country;

    @Min(value = 1, message = "GUESTS_INVALID")
    Integer guests;

    @Min(value = 0, message = "MIN_BEDROOMS_INVALID")
    Integer minBedrooms;

    @Min(value = 1, message = "MIN_BEDS_INVALID")
    Integer minBeds;

    @DecimalMin(value = "0.5", message = "MIN_BATHROOMS_INVALID")
    BigDecimal minBathrooms;

    @DecimalMin(value = "0.0", message = "MIN_PRICE_INVALID")
    BigDecimal minPrice;

    @DecimalMin(value = "0.0", message = "MAX_PRICE_INVALID")
    BigDecimal maxPrice;

    @Size(max = 20)
    List<PropertyType> propertyTypes;

    @Size(max = 20)
    List<RoomType> roomTypes;

    Boolean instantBook;

    Boolean petsAllowed;

    @Size(max = 30)
    String cancellationPolicyCode;

    @Size(max = 50)
    List<UUID> amenityIds;

    @Size(max = 50)
    List<@Size(max = 100) String> amenityNames;

    @DecimalMin(value = "-90.0", message = "LATITUDE_INVALID")
    @DecimalMax(value = "90.0", message = "LATITUDE_INVALID")
    BigDecimal latitude;

    @DecimalMin(value = "-180.0", message = "LONGITUDE_INVALID")
    @DecimalMax(value = "180.0", message = "LONGITUDE_INVALID")
    BigDecimal longitude;

    @DecimalMin(value = "0.1", message = "RADIUS_INVALID")
    Double radiusKm;

    LocalDate checkIn;

    LocalDate checkOut;

    @Size(max = 30, message = "SORT_BY_TOO_LONG")
    String sortBy;

    @Min(value = 1, message = "LIMIT_INVALID")
    @Max(value = 100, message = "LIMIT_INVALID")
    Integer limit;

    @AssertTrue(message = "PRICE_RANGE_INVALID")
    public boolean isPriceRangeValid() {
        return minPrice == null || maxPrice == null || minPrice.compareTo(maxPrice) <= 0;
    }

    @AssertTrue(message = "DATE_RANGE_INVALID")
    public boolean isDateRangeValid() {
        if (checkIn == null && checkOut == null) {
            return true;
        }
        return checkIn != null
                && checkOut != null
                && !checkIn.isBefore(LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))
                && checkOut.isAfter(checkIn)
                && !StayPriceCalculator.exceedsMaxStay(checkIn, checkOut);
    }

    @AssertTrue(message = "COORDINATES_INVALID")
    public boolean isCoordinatesValid() {
        boolean hasLatitude = latitude != null;
        boolean hasLongitude = longitude != null;
        return hasLatitude == hasLongitude && (radiusKm == null || hasLatitude);
    }
}
