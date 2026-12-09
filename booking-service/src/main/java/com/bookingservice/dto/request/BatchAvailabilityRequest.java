package com.bookingservice.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record BatchAvailabilityRequest(
        @NotEmpty @Size(max = 100) List<@NotNull UUID> listingIds,
        @NotNull LocalDate checkIn,
        @NotNull LocalDate checkOut
) {
    @AssertTrue(message = "checkOut must be after checkIn")
    public boolean isDateRangeValid() {
        return checkIn == null || checkOut == null || checkOut.isAfter(checkIn);
    }
}
