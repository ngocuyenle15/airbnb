package com.activityservice.service;

import com.activityservice.dto.ActivityRequest;
import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import com.activityservice.repository.RecommendationCacheRepository;
import com.activityservice.repository.UserActivityRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores user activities for recommendations.
 * <p>
 * Anti-manipulation (review finding AC1): the same (user, listing, event type) is stored at most
 * ONCE per UTC day, both across requests and inside one batch. Before this, one account could
 * loop POST /activities/batch (100 events per call, WISHLIST weight 4) and push any listing to
 * the top of the popularity list shown to every new user.
 */
@Service
public class ActivityIngestionService {

  private final UserActivityRepository userActivityRepository;
  private final RecommendationCacheRepository recommendationCacheRepository;
  private final Clock clock;

  @Autowired
  public ActivityIngestionService(
      UserActivityRepository userActivityRepository,
      RecommendationCacheRepository recommendationCacheRepository) {
    this(userActivityRepository, recommendationCacheRepository, Clock.systemUTC());
  }

  ActivityIngestionService(
      UserActivityRepository userActivityRepository,
      RecommendationCacheRepository recommendationCacheRepository,
      Clock clock) {
    this.userActivityRepository = userActivityRepository;
    this.recommendationCacheRepository = recommendationCacheRepository;
    this.clock = clock;
  }

  @Transactional
  public UserActivity save(ActivityRequest request) {
    Optional<UserActivity> existing = findToday(request);
    if (existing.isPresent()) {
      UserActivity existingActivity = existing.get();
      if (request.eventType() == ActivityEventType.VIEW) {
        // Refresh timestamp on same-day revisit so Recently Viewed ordering stays accurate without duplicating rows.
        existingActivity.setCreatedAt(Instant.now(clock));
        return userActivityRepository.save(existingActivity);
      }
      return existingActivity;
    }
    UserActivity saved = userActivityRepository.save(toEntity(request));
    if (invalidatesRecommendations(request.eventType())) {
      invalidateRecommendationCache(normalizeKeycloakUserIds(List.of(request.keycloakUserId())));
    }
    return saved;
  }

  /** Returns only the activities that were actually stored (duplicates are dropped). */
  @Transactional
  public List<UserActivity> saveAll(List<ActivityRequest> requests) {
    Set<String> seenInBatch = new HashSet<>();
    List<UserActivity> toStore = new ArrayList<>();
    for (ActivityRequest request : requests) {
      if (!seenInBatch.add(dedupeKey(request)) || findToday(request).isPresent()) {
        continue;
      }
      toStore.add(toEntity(request));
    }
    if (toStore.isEmpty()) {
      return List.of();
    }
    List<UserActivity> savedActivities = userActivityRepository.saveAll(toStore);
    invalidateRecommendationCache(
        toStore.stream()
            .filter(activity -> invalidatesRecommendations(activity.getEventType()))
            .map(UserActivity::getKeycloakUserId)
            .filter(id -> id != null && !id.isBlank())
            .collect(Collectors.toSet())
    );
    return savedActivities;
  }

  /**
   * AC2: VIEW/CLICK (weight 1-2) are by far the most frequent events; dropping the user's cached
   * recommendations on each of them forced a full recompute on almost every page load. They now only
   * show up when the cache expires (CollaborativeFilteringService CACHE_TTL). Strong intent signals
   * (WISHLIST, BOOKING) still refresh the user's recommendations immediately.
   */
  static boolean invalidatesRecommendations(ActivityEventType eventType) {
    return eventType == ActivityEventType.WISHLIST || eventType == ActivityEventType.BOOKING;
  }

  private Optional<UserActivity> findToday(ActivityRequest request) {
    return userActivityRepository
        .findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(
            request.keycloakUserId(), request.listingId(), request.eventType(), startOfTodayUtc());
  }

  private Instant startOfTodayUtc() {
    return LocalDate.now(clock.withZone(ZoneOffset.UTC)).atStartOfDay().toInstant(ZoneOffset.UTC);
  }

  private static String dedupeKey(ActivityRequest request) {
    return request.keycloakUserId() + '|' + request.listingId() + '|' + request.eventType();
  }

  private UserActivity toEntity(ActivityRequest request) {
    ActivityEventType type = request.eventType();
    UserActivity activity = new UserActivity();
    activity.setKeycloakUserId(request.keycloakUserId());
    activity.setListingId(request.listingId());
    activity.setEventType(type);
    activity.setEventWeight(type.getWeight());
    return activity;
  }

  private void invalidateRecommendationCache(Set<String> keycloakUserIds) {
    if (keycloakUserIds == null || keycloakUserIds.isEmpty()) {
      return;
    }
    keycloakUserIds.forEach(recommendationCacheRepository::deleteByKeycloakUserId);
  }

  private Set<String> normalizeKeycloakUserIds(List<String> keycloakUserIds) {
    if (keycloakUserIds == null || keycloakUserIds.isEmpty()) {
      return Set.of();
    }
    return keycloakUserIds.stream()
        .filter(id -> id != null && !id.isBlank())
        .collect(Collectors.toSet());
  }
}
