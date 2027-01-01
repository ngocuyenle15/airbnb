package com.listingservice.dto.request;

import com.listingservice.constant.RoomType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Optional overrides for suggesting a price on an existing listing before saving edits.
 * Any null field falls back to the persisted listing value.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ListingPriceSuggestionRequest {

    RoomType roomType;

    @Min(value = 0, message = "NUM_BEDROOMS_INVALID")
    Integer numBedrooms;

    @Min(value = 1, message = "NUM_BEDS_INVALID")
    Integer numBeds;

    @DecimalMin(value = "0.5", message = "NUM_BATHROOMS_INVALID")
    BigDecimal numBathrooms;

    @Min(value = 1, message = "MAX_GUESTS_INVALID")
    Integer maxGuests;

    @DecimalMin(value = "-90.0", message = "LATITUDE_INVALID")
    @DecimalMax(value = "90.0", message = "LATITUDE_INVALID")
    BigDecimal latitude;

    @DecimalMin(value = "-180.0", message = "LONGITUDE_INVALID")
    @DecimalMax(value = "180.0", message = "LONGITUDE_INVALID")
    BigDecimal longitude;

    String address;

    @Size(max = 100, message = "CITY_TOO_LONG")
    String city;

    @Size(max = 100, message = "STATE_TOO_LONG")
    String state;

    List<String> amenityNames;

    List<UUID> amenityIds;
}
