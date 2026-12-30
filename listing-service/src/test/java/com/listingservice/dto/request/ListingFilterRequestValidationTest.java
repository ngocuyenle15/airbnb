package com.listingservice.dto.request;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ListingFilterRequestValidationTest {

    @Test
    void rejectsContradictorySearchRangesAndPartialCoordinates() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        ListingFilterRequest request = ListingFilterRequest.builder()
                .minPrice(new BigDecimal("200"))
                .maxPrice(new BigDecimal("100"))
                .checkIn(LocalDate.now().plusDays(5))
                .checkOut(LocalDate.now().plusDays(3))
                .latitude(new BigDecimal("10.0"))
                .radiusKm(5.0)
                .build();

        assertThat(validator.validate(request)).hasSize(3);
    }

    @Test
    void rejectsStaysLongerThan366Nights() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        LocalDate checkIn = LocalDate.now().plusDays(5);

        assertThat(validator.validate(ListingFilterRequest.builder()
                .checkIn(checkIn).checkOut(checkIn.plusDays(366)).build())).isEmpty();
        assertThat(validator.validate(ListingFilterRequest.builder()
                .checkIn(checkIn).checkOut(checkIn.plusDays(367)).build())).hasSize(1);
    }
}
