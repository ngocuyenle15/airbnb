package com.ratingservice.service.impl;

import com.ratingservice.client.BookingReviewClient;
import com.ratingservice.client.UserProfileClient;
import com.ratingservice.dto.ApiResponse;
import com.ratingservice.dto.BookingReviewContextDTO;
import com.ratingservice.dto.RatingDTO;
import com.ratingservice.dto.UserProfileDTO;
import com.ratingservice.entity.Rating;
import com.ratingservice.repository.RatingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RatingServiceImplTest {

  @Mock
  private RatingRepository ratingRepository;

  @Mock
  private UserProfileClient userProfileClient;

  @Mock
  private BookingReviewClient bookingReviewClient;

  @InjectMocks
  private RatingServiceImpl ratingService;

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void createRating_shouldEnrichReviewerInfo() {
    String bookingId = UUID.randomUUID().toString();
    String listingId = UUID.randomUUID().toString();
    String guestId = UUID.randomUUID().toString();
    String hostId = UUID.randomUUID().toString();
    Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(guestId).build();
    SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));

    Rating rating = new Rating();
    rating.setId("rating-1");
    rating.setListingId(listingId);
    rating.setUserId(guestId);
    rating.setHostId(hostId);
    rating.setBookingId(bookingId);
    rating.setReview("Great stay");
    rating.setOverallRating(5.0);
    rating.setReviewerFullName("Nguyen Van A");
    rating.setReviewerAvatarUrl("https://img.example/avatar.png");

    when(ratingRepository.save(org.mockito.ArgumentMatchers.any(Rating.class))).thenReturn(rating);
    when(ratingRepository.existsByBookingId(bookingId)).thenReturn(false);
    ApiResponse<BookingReviewContextDTO> contextResponse = new ApiResponse<>();
    contextResponse.setData(new BookingReviewContextDTO(
        bookingId, listingId, guestId, hostId, "COMPLETED",
        LocalDate.now().minusDays(3), LocalDate.now().minusDays(1),
        null, null, null, true));
    when(bookingReviewClient.getReviewContext("Bearer token", bookingId)).thenReturn(contextResponse);
    when(userProfileClient.getByKeycloakUserId(guestId))
        .thenReturn(Optional.of(new UserProfileDTO(null, guestId, "Nguyen Van A", "https://img.example/avatar.png", false, null)));

    RatingDTO response = ratingService.createRating(new RatingDTO(
        null,
        listingId,
        guestId,
        hostId,
        bookingId,
        5.0,
        5.0,
        5.0,
        5.0,
        5.0,
        5.0,
        5.0,
        "Great stay",
        "Forged Reviewer",
        "https://evil.example/avatar.png",
        null,
        null,
        null));

    assertEquals("Nguyen Van A", response.getReviewerFullName());
    assertEquals("https://img.example/avatar.png", response.getReviewerAvatarUrl());
  }

  @Test
  void getRatingsByListing_shouldUseBatchUserProfiles() {
    Rating first = new Rating();
    first.setId("rating-1");
    first.setListingId("listing-1");
    first.setUserId("kc-user-1");
    first.setReview("First");

    Rating second = new Rating();
    second.setId("rating-2");
    second.setListingId("listing-1");
    second.setUserId("kc-user-2");
    second.setReview("Second");

    when(ratingRepository.findTop100ByListingIdOrderByCreatedAtDesc("listing-1"))
        .thenReturn(List.of(first, second));
    when(userProfileClient.getByKeycloakUserIds(anyCollection())).thenReturn(Map.of(
        "kc-user-1", new UserProfileDTO(null, "kc-user-1", "User One", "avatar-1", false, null),
        "kc-user-2", new UserProfileDTO(null, "kc-user-2", "User Two", "avatar-2", false, null)
    ));

    List<RatingDTO> response = ratingService.getRatingsByListing("listing-1");

    assertEquals("User One", response.get(0).getReviewerFullName());
    assertEquals("avatar-1", response.get(0).getReviewerAvatarUrl());
    assertEquals("User Two", response.get(1).getReviewerFullName());
    assertEquals("avatar-2", response.get(1).getReviewerAvatarUrl());
    verify(userProfileClient).getByKeycloakUserIds(anyCollection());
    verify(ratingRepository, never()).saveAll(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void getRating_shouldAllowMissingUserProfile() {
    Rating rating = new Rating();
    rating.setId("rating-1");
    rating.setListingId("listing-1");
    rating.setUserId("kc-user-404");
    rating.setReview("Missing profile");

    when(ratingRepository.findById("rating-1")).thenReturn(Optional.of(rating));
    when(userProfileClient.getByKeycloakUserId("kc-user-404")).thenReturn(Optional.empty());

    RatingDTO response = ratingService.getRating("rating-1");

    assertNull(response.getReviewerFullName());
    assertNull(response.getReviewerAvatarUrl());
  }

  @Test
  void getAverageRating_shouldReadAggregateProjection() {
    RatingRepository.RatingSummaryProjection summary =
        mock(RatingRepository.RatingSummaryProjection.class);
    when(summary.getAvgRating()).thenReturn(4.5);
    when(ratingRepository.getListingRatingSummary("listing-1")).thenReturn(summary);

    assertEquals(4.5, ratingService.getAverageRating("listing-1"));
  }

  @Test
  void getListingRatingSummary_shouldReadAggregateProjection() {
    RatingRepository.RatingSummaryProjection summary =
        mock(RatingRepository.RatingSummaryProjection.class);
    when(summary.getReviewCount()).thenReturn(3L);
    when(summary.getAvgRating()).thenReturn(4.25);
    when(ratingRepository.getListingRatingSummary("listing-1")).thenReturn(summary);

    Map<String, Object> result = ratingService.getListingRatingSummary("listing-1");

    assertEquals(3L, result.get("reviewCount"));
    assertEquals(4.25, result.get("overallRating"));
  }

  @Test
  void getHostRatingSummary_shouldReturnZerosForEmptyAggregate() {
    RatingRepository.RatingSummaryProjection summary =
        mock(RatingRepository.RatingSummaryProjection.class);
    when(ratingRepository.getHostRatingSummary("host-1")).thenReturn(summary);

    Map<String, Object> result = ratingService.getHostRatingSummary("host-1");

    assertEquals(0L, result.get("reviewCount"));
    assertEquals(0.0, result.get("overallRating"));
  }
}
