package com.listingservice.service;

import com.listingservice.dto.response.RecentlyViewedItemResponse;
import com.listingservice.dto.response.RecentlyViewedResponse;
import com.listingservice.repository.client.RecentlyViewedServiceFeignClient;
import com.listingservice.repository.client.UserServiceFeignClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecentlyViewedClientTest {

    @Mock
    RecentlyViewedServiceFeignClient recentlyViewedServiceFeignClient;

    @Mock
    UserServiceFeignClient userServiceFeignClient;

    @Test
    void blankUserIdSkipsRemoteCallAndReturnsEmpty() {
        RecentlyViewedClient recentlyViewedClient = new RecentlyViewedClient(
                recentlyViewedServiceFeignClient,
                userServiceFeignClient
        );

        List<UUID> result = recentlyViewedClient.getRecentlyViewedListingIds(" ", 4);

        assertThat(result).isEmpty();
        verifyNoInteractions(recentlyViewedServiceFeignClient, userServiceFeignClient);
    }

    @Test
    void fetchesRecentlyViewedForKeycloakUserWithoutLegacyFallback() {
        RecentlyViewedClient recentlyViewedClient = new RecentlyViewedClient(
                recentlyViewedServiceFeignClient,
                userServiceFeignClient
        );

        when(recentlyViewedServiceFeignClient.getRecentlyViewed(eq("kc-123"), eq(4)))
                .thenReturn(new RecentlyViewedResponse(
                        "kc-123",
                        List.of(new RecentlyViewedItemResponse("33333333-3333-3333-3333-333333333333", Instant.parse("2026-06-28T03:00:00Z")))
                ));

        List<UUID> result = recentlyViewedClient.getRecentlyViewedListingIds("kc-123", 4);

        assertThat(result).containsExactly(UUID.fromString("33333333-3333-3333-3333-333333333333"));
        verifyNoInteractions(userServiceFeignClient);
    }
}
