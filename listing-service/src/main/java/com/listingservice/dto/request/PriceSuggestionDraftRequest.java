package com.listingservice.dto.request;

import com.listingservice.constant.RoomType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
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

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class PriceSuggestionDraftRequest {

    @NotNull(message = "ROOM_TYPE_REQUIRED")
    RoomType roomType;

    @NotNull(message = "NUM_BEDROOMS_REQUIRED")
    @Min(value = 0, message = "NUM_BEDROOMS_INVALID")
    Integer numBedrooms;

    @NotNull(message = "NUM_BEDS_REQUIRED")
    @Min(value = 1, message = "NUM_BEDS_INVALID")
    Integer numBeds;

    @NotNull(message = "NUM_BATHROOMS_REQUIRED")
    @DecimalMin(value = "0.5", message = "NUM_BATHROOMS_INVALID")
    BigDecimal numBathrooms;

    @NotNull(message = "MAX_GUESTS_REQUIRED")
    @Min(value = 1, message = "MAX_GUESTS_INVALID")
    Integer maxGuests;

    @NotNull(message = "LATITUDE_REQUIRED")
    @DecimalMin(value = "-90.0", message = "LATITUDE_INVALID")
    @DecimalMax(value = "90.0", message = "LATITUDE_INVALID")
    BigDecimal latitude;

    @NotNull(message = "LONGITUDE_REQUIRED")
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
