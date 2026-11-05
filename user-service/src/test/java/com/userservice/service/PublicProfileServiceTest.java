package com.userservice.service;

import com.userservice.entity.HostProfile;
import com.userservice.entity.User;
import com.userservice.repository.ListingServiceClient;
import com.userservice.repository.RatingServiceClient;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicProfileServiceTest {

    @Test
    void exposesTheStoredGovernmentIdVerificationState() {
        UserRepository userRepository = mock(UserRepository.class);
        PublicProfileService service = new PublicProfileService(
                userRepository,
                mock(ListingServiceClient.class),
                mock(RatingServiceClient.class),
                Runnable::run
        );
        User user = new User();
        user.setKeycloakUserId("host-1");
        user.setFirstName("Test");
        user.setLastName("Host");
        user.setCreatedAt(LocalDateTime.now());
        HostProfile hostProfile = new HostProfile();
        hostProfile.setGovernmentIdVerified(false);
        user.setHostProfile(hostProfile);
        when(userRepository.findByKeycloakUserId("host-1")).thenReturn(Optional.of(user));

        var response = service.getByKeycloakUserId("host-1").orElseThrow();

        assertThat(response.identityVerified()).isFalse();
    }

    @Test
    void distinguishesUnavailableDependenciesFromEmptyProfileData() {
        UserRepository userRepository = mock(UserRepository.class);
        ListingServiceClient listingClient = mock(ListingServiceClient.class);
        RatingServiceClient ratingClient = mock(RatingServiceClient.class);
        PublicProfileService service = new PublicProfileService(
                userRepository, listingClient, ratingClient, Runnable::run);
        User user = new User();
        user.setKeycloakUserId("host-1");
        user.setFirstName("Test");
        user.setLastName("Host");
        user.setCreatedAt(LocalDateTime.now());
        when(userRepository.findByKeycloakUserId("host-1")).thenReturn(Optional.of(user));
        when(listingClient.getListingsByHostPaginated(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new RuntimeException("listing unavailable"));
        when(ratingClient.getReviewsByHost(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new RuntimeException("rating unavailable"));
        when(ratingClient.getHostRatingSummary(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new RuntimeException("rating unavailable"));

        Map<String, Object> payload = service.getProfilePayload("host-1", 0, 0).orElseThrow();

        assertThat(payload.get("unavailableSections"))
                .isEqualTo(java.util.List.of("reviews", "listings", "ratingSummary"));
    }
}
