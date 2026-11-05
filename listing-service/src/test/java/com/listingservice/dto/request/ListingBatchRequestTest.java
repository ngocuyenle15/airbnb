package com.listingservice.dto.request;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ListingBatchRequestTest {

    @Test
    void rejectsListingBatchesAboveOneHundredIds() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        var request = new ListingBatchRequest(Collections.nCopies(101, UUID.randomUUID()));

        assertThat(validator.validate(request)).isNotEmpty();
    }
}
