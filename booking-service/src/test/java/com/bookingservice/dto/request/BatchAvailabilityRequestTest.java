package com.bookingservice.dto.request;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Collections;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BatchAvailabilityRequestTest {

    @Test
    void rejectsOversizedAndReversedAvailabilityRequests() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        LocalDate checkIn = LocalDate.now().plusDays(2);
        var request = new BatchAvailabilityRequest(
                Collections.nCopies(101, UUID.randomUUID()),
                checkIn,
                checkIn.minusDays(1)
        );

        assertThat(validator.validate(request)).hasSize(2);
    }
}
