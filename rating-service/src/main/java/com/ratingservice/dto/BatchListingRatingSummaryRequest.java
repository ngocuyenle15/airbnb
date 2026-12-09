package com.ratingservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchListingRatingSummaryRequest(
    @NotEmpty @Size(max = 100)
    List<@NotBlank @Size(max = 100) String> listingIds
) {
}
