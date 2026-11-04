package com.listingservice.security;

import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListingAuthorizationServiceTest {

    @Mock
    private ListingRepository listingRepository;

    private ListingAuthorizationService authorizationService;

    @BeforeEach
    void setUp() {
        authorizationService = new ListingAuthorizationService(listingRepository);
    }

    @Test
    void authorizesTheHostThatOwnsTheListing() {
        UUID listingId = UUID.randomUUID();
        JwtAuthenticationToken authentication = authentication("host-123");
        when(listingRepository.existsByListingIdAndHostId(listingId, "host-123")).thenReturn(true);

        assertThat(authorizationService.isOwner(listingId, authentication)).isTrue();
        verify(listingRepository).existsByListingIdAndHostId(listingId, "host-123");
    }

    @Test
    void rejectsAHostThatDoesNotOwnTheListing() {
        UUID listingId = UUID.randomUUID();
        JwtAuthenticationToken authentication = authentication("other-host");
        when(listingRepository.existsByListingIdAndHostId(listingId, "other-host")).thenReturn(false);

        assertThat(authorizationService.isOwner(listingId, authentication)).isFalse();
    }

    private JwtAuthenticationToken authentication(String subject) {
        Jwt jwt = new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", subject)
        );
        return new JwtAuthenticationToken(jwt, java.util.List.of(new SimpleGrantedAuthority("ROLE_HOST")));
    }
}
