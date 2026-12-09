package com.activityservice.service;

import com.activityservice.repository.RecommendationCacheRepository;
import com.activityservice.repository.UserActivityRepository;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ActivityCleanupJob {
  private static final Logger log = LoggerFactory.getLogger(ActivityCleanupJob.class);
  private static final Duration CACHE_RETENTION = Duration.ofHours(12);
  private static final Duration ACTIVITY_RETENTION = Duration.ofDays(90);

  private final RecommendationCacheRepository recommendationCacheRepository;
  private final UserActivityRepository userActivityRepository;

  public ActivityCleanupJob(
      RecommendationCacheRepository recommendationCacheRepository,
      UserActivityRepository userActivityRepository) {
    this.recommendationCacheRepository = recommendationCacheRepository;
    this.userActivityRepository = userActivityRepository;
  }

  @Scheduled(cron = "${activity.cleanup.cron:0 15 3 * * *}")
  @Transactional
  public void purgeStaleRecords() {
    Instant now = Instant.now();
    int deletedCache = recommendationCacheRepository.deleteOlderThan(now.minus(CACHE_RETENTION));
    int deletedActivities = userActivityRepository.deleteOlderThan(now.minus(ACTIVITY_RETENTION));
    if (deletedCache > 0 || deletedActivities > 0) {
      log.info("Purged {} stale recommendation cache rows and {} aged activity rows", deletedCache, deletedActivities);
    }
  }
}
