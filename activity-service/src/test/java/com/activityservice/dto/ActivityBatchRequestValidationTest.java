package com.activityservice.dto;

import com.activityservice.model.ActivityEventType;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityBatchRequestValidationTest {

  @Test
  void rejectsOversizedBatches() {
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      var activity = new ActivityRequest("user-1", "listing-1", ActivityEventType.VIEW);
      var request = new ActivityBatchRequest(Collections.nCopies(101, activity));

      assertThat(factory.getValidator().validate(request))
          .anyMatch(violation -> violation.getPropertyPath().toString().equals("activities"));
    }
  }
}
