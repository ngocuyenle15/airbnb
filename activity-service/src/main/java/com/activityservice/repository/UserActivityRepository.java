package com.activityservice.repository;

import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserActivityRepository extends JpaRepository<UserActivity, Long> {

  interface UserListingWeightProjection {
    String getKeycloakUserId();

    String getListingId();

    double getWeight();
  }

  interface ListingPopularityProjection {
    String getListingId();

    double getWeight();
  }

  List<UserActivity> findByKeycloakUserId(String keycloakUserId);

  Optional<UserActivity> findFirstByKeycloakUserIdAndListingIdAndEventTypeAndCreatedAtGreaterThanEqual(
      String keycloakUserId, String listingId, ActivityEventType eventType, Instant since);

  List<UserActivity> findByKeycloakUserIdAndEventTypeOrderByCreatedAtDesc(
      String keycloakUserId,
      com.activityservice.model.ActivityEventType eventType,
      Pageable pageable);

  List<UserActivity> findByEventTypeOrderByCreatedAtDesc(
      com.activityservice.model.ActivityEventType eventType,
      Pageable pageable);

  @Query("""
      select ua.keycloakUserId as keycloakUserId, ua.listingId as listingId, sum(ua.eventWeight) as weight
      from UserActivity ua
      where ua.createdAt >= :since
      group by ua.keycloakUserId, ua.listingId
      order by max(ua.createdAt) desc
      """)
  List<UserListingWeightProjection> findRecentUserListingWeights(Instant since, Pageable pageable);

  @Query("""
      select ua.keycloakUserId as keycloakUserId, ua.listingId as listingId, sum(ua.eventWeight) as weight
      from UserActivity ua
      where ua.keycloakUserId = :keycloakUserId and ua.createdAt >= :since
      group by ua.keycloakUserId, ua.listingId
      order by sum(ua.eventWeight) desc
      """)
  List<UserListingWeightProjection> findUserListingWeights(
      String keycloakUserId,
      Instant since,
      Pageable pageable);

  @Query("""
      select ua.listingId as listingId, sum(ua.eventWeight) as weight
      from UserActivity ua
      where ua.createdAt >= :since
      group by ua.listingId
      order by sum(ua.eventWeight) desc
      """)
  List<ListingPopularityProjection> findListingPopularity(Instant since, Pageable pageable);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("delete from UserActivity ua where ua.createdAt < :cutoff")
  int deleteOlderThan(@Param("cutoff") Instant cutoff);
}

