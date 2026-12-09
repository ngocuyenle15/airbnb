package com.listingservice.service;

import com.listingservice.dto.response.RecommendationItemResponse;
import com.listingservice.dto.response.RecommendationResponse;
import com.listingservice.repository.client.RecommendationServiceFeignClient;
import com.listingservice.repository.client.UserServiceFeignClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecommendationClientTest {

    @Mock
    RecommendationServiceFeignClient recommendationServiceFeignClient;

    @Mock
    UserServiceFeignClient userServiceFeignClient;

    @Test
    void blankUserIdSkipsRemoteCallAndReturnsEmpty() {
        RecommendationClient recommendationClient = new RecommendationClient(
                recommendationServiceFeignClient,
                userServiceFeignClient
        );

        List<UUID> result = recommendationClient.getRecommendedListingIds("   ", 3);

        assertThat(result).isEmpty();
        verifyNoInteractions(recommendationServiceFeignClient, userServiceFeignClient);
    }

    @Test
    void fetchesRecommendationsForKeycloakUserWithoutLegacyFallback() {
        RecommendationClient recommendationClient = new RecommendationClient(
                recommendationServiceFeignClient,
                userServiceFeignClient
        );

        when(recommendationServiceFeignClient.recommendForUser(eq("kc-456"), eq(3)))
                .thenReturn(new RecommendationResponse(
                        "kc-456",
                        List.of(new RecommendationItemResponse("33333333-3333-3333-3333-333333333333", 7.2, "COLLABORATIVE"))
                ));

        List<UUID> result = recommendationClient.getRecommendedListingIds("kc-456", 3);

        assertThat(result).containsExactly(UUID.fromString("33333333-3333-3333-3333-333333333333"));
        verifyNoInteractions(userServiceFeignClient);
    }
}
