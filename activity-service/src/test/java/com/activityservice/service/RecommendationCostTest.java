package com.activityservice.service;

import com.activityservice.dto.ActivityRequest;
import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import com.activityservice.repository.RecommendationCacheRepository;
import com.activityservice.repository.UserActivityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AC2: recommendation recompute must be rare and bounded. */
class RecommendationCostTest {

    private static final Instant NOW = Instant.parse("2026-11-21T15:30:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private UserActivityRepository activities;
    private RecommendationCacheRepository cache;
    private ActivityIngestionService ingestion;

    @BeforeEach
    void setUp() {
        activities = mock(UserActivityRepository.class);
        cache = mock(RecommendationCacheRepository.class);
        ingestion = new ActivityIngestionService(activities, cache, clock);
        when(activities.findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(activities.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(activities.save(any(UserActivity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void viewsAndClicksDoNotDropTheRecommendationCache() {
        ingestion.save(new ActivityRequest("u", "listing-1", ActivityEventType.VIEW));
        ingestion.save(new ActivityRequest("u", "listing-2", ActivityEventType.CLICK));
        ingestion.saveAll(List.of(
                new ActivityRequest("u", "listing-3", ActivityEventType.VIEW),
                new ActivityRequest("v", "listing-3", ActivityEventType.CLICK)));

        verify(cache, never()).deleteByKeycloakUserId(anyString());
    }

    @Test
    void strongIntentEventsStillRefreshOnlyTheirUsers() {
        ingestion.save(new ActivityRequest("u", "listing-1", ActivityEventType.WISHLIST));
        ingestion.saveAll(List.of(
                new ActivityRequest("v", "listing-1", ActivityEventType.BOOKING),
                new ActivityRequest("w", "listing-1", ActivityEventType.VIEW)));

        verify(cache).deleteByKeycloakUserId("u");
        verify(cache).deleteByKeycloakUserId("v");
        verify(cache, never()).deleteByKeycloakUserId("w");
    }

    @Test
    void everyAggregateIsLimitedToTheActivityWindow() {
        CollaborativeFilteringService service = new CollaborativeFilteringService(activities, cache, clock);
        when(cache.findByKeycloakUserIdAndCalculatedAtAfterOrderByRankPositionAsc(eq("u"), any())).thenReturn(List.of());
        when(activities.findListingPopularity(any(), any())).thenReturn(List.of());
        when(activities.findRecentUserListingWeights(any(), any())).thenReturn(List.of());
        when(activities.findUserListingWeights(eq("u"), any(), any())).thenReturn(List.of(weight("u", "A")));

        service.recommend("u", 10);

        Instant since = NOW.minus(Duration.ofDays(90));
        assertThat(CollaborativeFilteringService.ACTIVITY_WINDOW).isEqualTo(Duration.ofDays(90));
        verify(activities).findListingPopularity(eq(since), any());
        verify(activities).findRecentUserListingWeights(eq(since), any());
        verify(activities).findUserListingWeights(eq("u"), eq(since), any());
    }

    private static UserActivityRepository.UserListingWeightProjection weight(String user, String listing) {
        return new UserActivityRepository.UserListingWeightProjection() {
            public String getKeycloakUserId() { return user; }
            public String getListingId() { return listing; }
            public double getWeight() { return 1.0; }
        };
    }
}
