package com.ratingservice.service.impl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RatingPhotoValidationTest {

  @Test
  void acceptsOnlySecureCloudinaryReviewFolderImageUrls() {
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "https://res.cloudinary.com/demo/image/upload/v1/airbnb/reviews/photos/photo.jpg"))
        .isTrue();
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "https://res.cloudinary.com/demo/image/upload/v1/airbnb/reviews/photos/photo.jpg", "demo"))
        .isTrue();
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "https://res.cloudinary.com/other/image/upload/v1/airbnb/reviews/photos/photo.jpg", "demo"))
        .isFalse();
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "https://res.cloudinary.com/demo/image/upload/v1/other-folder/photo.jpg"))
        .isFalse();
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "http://res.cloudinary.com/demo/image/upload/v1/airbnb/reviews/photos/photo.jpg"))
        .isFalse();
    assertThat(RatingServiceImpl.isTrustedReviewPhotoUrl(
        "https://evil.example/image/upload/airbnb/reviews/photos/photo.jpg"))
        .isFalse();
  }
}
