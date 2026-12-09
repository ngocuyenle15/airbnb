package com.ratingservice.service.impl;

import com.ratingservice.dto.RatingPhotoDTO;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class RatingStabilizationRegressionTest {

  @Test
  void springBootKafkaAutoConfigurationIsOnClasspath() throws Exception {
    Class<?> autoConfig = Class.forName(
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration");
    assertThat(autoConfig).isNotNull();
  }

  @Test
  void ratingPhotoDtoDoesNotExposePublicIdInSerializedJson() {
    RatingPhotoDTO dto = new RatingPhotoDTO(
        "p1",
        "https://res.cloudinary.com/demo/image/upload/v1/airbnb/reviews/photos/a.jpg",
        "airbnb/reviews/photos/a",
        0,
        LocalDateTime.now());

    ObjectMapper mapper = new ObjectMapper();
    String json = mapper.writeValueAsString(dto);
    assertThat(json).contains("imageUrl");
    assertThat(json).doesNotContain("publicId");
    assertThat(json).doesNotContain("airbnb/reviews/photos/a\"");

    // Still accepted on write (deserialization)
    RatingPhotoDTO deserialized = mapper.readValue(
        "{\"imageUrl\":\"https://res.cloudinary.com/demo/image/upload/v1/airbnb/reviews/photos/a.jpg\",\"publicId\":\"airbnb/reviews/photos/a\"}",
        RatingPhotoDTO.class);
    assertThat(deserialized.getPublicId()).isEqualTo("airbnb/reviews/photos/a");
  }
}
