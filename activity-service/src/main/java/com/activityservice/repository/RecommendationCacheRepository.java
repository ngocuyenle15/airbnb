package com.activityservice.repository;

import com.activityservice.model.UserRecommendationCache;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RecommendationCacheRepository extends JpaRepository<UserRecommendationCache, Long> {

  List<UserRecommendationCache> findByKeycloakUserIdAndCalculatedAtAfterOrderByRankPositionAsc(
      String keycloakUserId,
      Instant calculatedAtAfter);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("delete from UserRecommendationCache cache where cache.keycloakUserId = :keycloakUserId")
  int deleteByKeycloakUserId(@Param("keycloakUserId") String keycloakUserId);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("delete from UserRecommendationCache cache where cache.calculatedAt < :cutoff")
  int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
