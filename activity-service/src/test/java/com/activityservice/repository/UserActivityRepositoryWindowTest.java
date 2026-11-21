package com.activityservice.repository;

import com.activityservice.model.ActivityEventType;
import com.activityservice.model.UserActivity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** AC2: the aggregate queries must honour the time window, and the supporting indexes must exist. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UserActivityRepositoryWindowTest {

    @Autowired
    UserActivityRepository repository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private void activity(String user, String listing, ActivityEventType type, Instant createdAt) {
        UserActivity activity = new UserActivity();
        activity.setKeycloakUserId(user);
        activity.setListingId(listing);
        activity.setEventType(type);
        activity.setEventWeight(type.getWeight());
        ReflectionTestUtils.setField(activity, "createdAt", createdAt);
        repository.saveAndFlush(activity);
    }

    @Test
    void aggregatesIgnoreActivityOlderThanTheWindow() {
        Instant now = Instant.now();
        Instant since = now.minus(Duration.ofDays(90));
        activity("old-user", "old-listing", ActivityEventType.BOOKING, now.minus(Duration.ofDays(200)));
        activity("u", "new-listing", ActivityEventType.VIEW, now.minus(Duration.ofDays(1)));
        activity("u", "old-listing", ActivityEventType.BOOKING, now.minus(Duration.ofDays(120)));

        assertThat(repository.findListingPopularity(since, PageRequest.of(0, 10)))
                .extracting(UserActivityRepository.ListingPopularityProjection::getListingId)
                .containsExactly("new-listing");
        assertThat(repository.findRecentUserListingWeights(since, PageRequest.of(0, 10)))
                .extracting(UserActivityRepository.UserListingWeightProjection::getListingId)
                .containsExactly("new-listing");
        assertThat(repository.findUserListingWeights("u", since, PageRequest.of(0, 10)))
                .extracting(UserActivityRepository.UserListingWeightProjection::getListingId)
                .containsExactly("new-listing");
    }

    @Test
    void supportingIndexesAreCreated() {
        List<String> indexes = jdbcTemplate.queryForList(
                "select lower(index_name) from information_schema.indexes where upper(table_name) = 'USER_ACTIVITIES'",
                String.class);
        assertThat(indexes).contains(
                "idx_activity_dedupe",
                "idx_activity_user_created",
                "idx_activity_user_type_created",
                "idx_activity_type_created",
                "idx_activity_created_at");
    }
}
