package com.activityservice.controller;

import com.activityservice.dto.ActivityRequest;
import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import com.activityservice.service.ActivityIngestionService;
import com.activityservice.service.CollaborativeFilteringService;
import com.activityservice.service.RecentlyViewedService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActivityControllerSecurityTest {

  @Mock
  private ActivityIngestionService activityIngestionService;

  @Mock
  private CollaborativeFilteringService collaborativeFilteringService;

  @Mock
  private RecentlyViewedService recentlyViewedService;

  @Test
  void storesJwtSubjectInsteadOfClientSuppliedUserId() {
    ActivityController controller = new ActivityController(activityIngestionService);
    UserActivity stored = mock(UserActivity.class);
    when(stored.getId()).thenReturn(10L);
    when(activityIngestionService.save(org.mockito.ArgumentMatchers.any())).thenReturn(stored);

    controller.createActivity(
        jwt("verified-user"),
        new ActivityRequest("forged-user", "listing-1", ActivityEventType.VIEW));

    ArgumentCaptor<ActivityRequest> request = ArgumentCaptor.forClass(ActivityRequest.class);
    verify(activityIngestionService).save(request.capture());
    assertThat(request.getValue().keycloakUserId()).isEqualTo("verified-user");
  }

  @Test
  void rejectsUserSuppliedBookingActivity() {
    ActivityController controller = new ActivityController(activityIngestionService);

    assertThatThrownBy(() -> controller.createActivity(
        jwt("user-1"),
        new ActivityRequest("user-1", "listing-1", ActivityEventType.BOOKING)))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("403");

    verify(activityIngestionService, never()).save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void trustedBookingServiceStoresTheRequestedUserId() {
    ActivityController controller = new ActivityController(activityIngestionService);
    UserActivity stored = mock(UserActivity.class);
    when(stored.getId()).thenReturn(11L);
    when(activityIngestionService.save(org.mockito.ArgumentMatchers.any())).thenReturn(stored);
    Jwt bookingServiceJwt = Jwt.withTokenValue("token")
        .header("alg", "none")
        .subject("service-account-booking-service")
        .claim("azp", "booking_service")
        .claim("realm_access", java.util.Map.of("roles", java.util.List.of("SERVICE_BOOKING")))
        .build();

    controller.createActivity(
        bookingServiceJwt,
        new ActivityRequest("guest-user", "listing-1", ActivityEventType.BOOKING));

    ArgumentCaptor<ActivityRequest> request = ArgumentCaptor.forClass(ActivityRequest.class);
    verify(activityIngestionService).save(request.capture());
    assertThat(request.getValue().keycloakUserId()).isEqualTo("guest-user");
  }

  @Test
  void rejectsRecommendationAndHistoryAccessForAnotherUser() {
    Jwt jwt = jwt("current-user");
    RecommendationController recommendationController =
        new RecommendationController(collaborativeFilteringService);
    RecentlyViewedController recentlyViewedController =
        new RecentlyViewedController(recentlyViewedService);

    assertThatThrownBy(() -> recommendationController.recommendForUser("victim-user", 10, jwt))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("403");
    assertThatThrownBy(() -> recentlyViewedController.getRecentlyViewed("victim-user", 10, jwt))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("403");

    verify(collaborativeFilteringService, never()).recommend("victim-user", 10);
    verify(recentlyViewedService, never()).getRecentlyViewed("victim-user", 10);
  }

  private Jwt jwt(String subject) {
    return Jwt.withTokenValue("token")
        .header("alg", "none")
        .subject(subject)
        .build();
  }
}
