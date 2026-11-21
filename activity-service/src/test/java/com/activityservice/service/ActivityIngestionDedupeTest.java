package com.activityservice.service;

import com.activityservice.dto.ActivityRequest;
import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import com.activityservice.repository.RecommendationCacheRepository;
import com.activityservice.repository.UserActivityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Review finding AC1: one account looping /activities/batch could push any listing to the top. */
class ActivityIngestionDedupeTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-21T15:30:00Z"), ZoneOffset.UTC);
    private UserActivityRepository repository;
    private ActivityIngestionService service;

    @BeforeEach
    void setUp() {
        repository = mock(UserActivityRepository.class);
        service = new ActivityIngestionService(repository, mock(RecommendationCacheRepository.class), clock);
        when(repository.findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(repository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.save(any(UserActivity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @SuppressWarnings("unchecked")
    @Test
    void batchOfHundredIdenticalWishlistEventsStoresOne() {
        List<ActivityRequest> batch = Collections.nCopies(100,
                new ActivityRequest("attacker", "listing-1", ActivityEventType.WISHLIST));
        assertThat(service.saveAll(batch)).hasSize(1);
        ArgumentCaptor<List<UserActivity>> stored = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(stored.capture());
        assertThat(stored.getValue()).hasSize(1);
    }

    @Test
    void differentTypesOrListingsAreKept() {
        List<ActivityRequest> batch = List.of(
                new ActivityRequest("u", "listing-1", ActivityEventType.VIEW),
                new ActivityRequest("u", "listing-1", ActivityEventType.CLICK),
                new ActivityRequest("u", "listing-1", ActivityEventType.WISHLIST),
                new ActivityRequest("u", "listing-2", ActivityEventType.VIEW),
                new ActivityRequest("other", "listing-1", ActivityEventType.VIEW));
        assertThat(service.saveAll(batch)).hasSize(5);
    }

    @Test
    void repeatAcrossRequestsTheSameDayIsDropped() {
        UserActivity existing = new UserActivity();
        when(repository.findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(
                "u", "listing-1", ActivityEventType.WISHLIST, Instant.parse("2026-11-21T00:00:00Z")))
                .thenReturn(Optional.of(existing));

        assertThat(service.saveAll(List.of(new ActivityRequest("u", "listing-1", ActivityEventType.WISHLIST)))).isEmpty();
        verify(repository, never()).saveAll(anyList());
        assertThat(service.save(new ActivityRequest("u", "listing-1", ActivityEventType.WISHLIST))).isSameAs(existing);
        verify(repository, never()).save(any(UserActivity.class));
    }

    @Test
    void dedupeWindowStartsAtUtcMidnight() {
        service.save(new ActivityRequest("u", "listing-1", ActivityEventType.VIEW));
        verify(repository).findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(
                eq("u"), eq("listing-1"), eq(ActivityEventType.VIEW), eq(Instant.parse("2026-11-21T00:00:00Z")));
    }
}
