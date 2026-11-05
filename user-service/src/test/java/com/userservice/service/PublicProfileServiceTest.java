package com.userservice.service;

import com.userservice.entity.HostProfile;
import com.userservice.entity.User;
import com.userservice.repository.ListingServiceClient;
import com.userservice.repository.RatingServiceClient;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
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
}
