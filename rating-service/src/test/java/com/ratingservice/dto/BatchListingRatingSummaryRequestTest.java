package com.ratingservice.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class BatchListingRatingSummaryRequestTest {

  @Test
  void rejectsOversizedRatingSummaryBatches() {
    var validator = Validation.buildDefaultValidatorFactory().getValidator();
    var request = new BatchListingRatingSummaryRequest(Collections.nCopies(101, "listing-id"));

    assertThat(validator.validate(request)).isNotEmpty();
  }
}
