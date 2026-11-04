package com.listingservice.security;

import com.listingservice.repository.ListingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ListingAuthorizationService {

    private final ListingRepository listingRepository;

    public boolean isOwner(UUID listingId, Authentication authentication) {
        if (listingId == null
                || authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || jwt.getSubject() == null
                || jwt.getSubject().isBlank()) {
            return false;
        }

        return listingRepository.existsByListingIdAndHostId(listingId, jwt.getSubject());
    }

    public boolean isCurrentUser(String keycloakUserId, Authentication authentication) {
        return keycloakUserId != null
                && authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof Jwt jwt
                && keycloakUserId.equals(jwt.getSubject());
    }
}
