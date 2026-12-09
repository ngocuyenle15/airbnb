package com.listingservice.security;

import com.listingservice.constant.ListingStatus;
import com.listingservice.entity.Listing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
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

    public void assertCanReadListing(UUID listingId, Authentication authentication) {
        if (hasPrivilegedReadRole(authentication)) {
            if (!listingRepository.existsById(listingId)) {
                throw new AppException(ErrorCode.LISTING_NOT_FOUND);
            }
            return;
        }
        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        if (listing.getStatus() == ListingStatus.ACTIVE) {
            return;
        }
        if (isCurrentUser(listing.getHostId(), authentication)) {
            return;
        }
        throw new AppException(ErrorCode.LISTING_NOT_FOUND);
    }

    private boolean hasPrivilegedReadRole(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getAuthorities() == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> {
                    String role = authority.getAuthority();
                    return "ROLE_ADMIN".equals(role)
                            || "ADMIN".equals(role)
                            || "ROLE_SERVICE_BOOKING".equals(role)
                            || "SERVICE_BOOKING".equals(role);
                });
    }
}
