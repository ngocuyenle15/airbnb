package com.bookingservice.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ListingAvailabilityCheckResponse {
    private UUID listingId;
    private LocalDate checkIn;
    private LocalDate checkOut;
    private boolean available;
    private String reason;
    private List<LocalDate> unavailableDates;
    private Integer minNightsRequired;
    private Integer maxNightsAllowed;
}
