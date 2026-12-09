package com.ratingservice.dto;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RatingDTOExposureTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void omitsInternalBookingAndHostReferencesFromResponses() {
    RatingDTO rating = new RatingDTO();
    rating.setId("rating-1");
    rating.setListingId("listing-1");
    rating.setUserId("reviewer-1");
    rating.setHostId("host-1");
    rating.setBookingId("booking-1");

    String json = objectMapper.writeValueAsString(rating);

    assertThat(json)
        .contains("\"listingId\":\"listing-1\"")
        .contains("\"userId\":\"reviewer-1\"")
        .doesNotContain("host-1")
        .doesNotContain("booking-1");
  }

  @Test
  void stillAcceptsBookingReferenceWhenCreatingAReview() {
    RatingDTO rating = objectMapper.readValue(
        "{\"bookingId\":\"booking-1\",\"hostId\":\"ignored-host\"}",
        RatingDTO.class);

    assertThat(rating.getBookingId()).isEqualTo("booking-1");
    assertThat(rating.getHostId()).isEqualTo("ignored-host");
  }
}
