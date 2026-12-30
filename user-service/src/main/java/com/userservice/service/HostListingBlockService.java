package com.userservice.service;

import com.userservice.repository.ListingServiceClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Propagates an account block/unblock to listing-service so the host's listings stop (or resume) being
 * public and bookable. Uses the acting admin's own token. The account change is never rolled back when
 * this fails: the caller reports it and the admin repeats the (idempotent) action.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HostListingBlockService {
  private final ListingServiceClient listingServiceClient;

  /** @return false when listing-service could not be updated. */
  public boolean propagate(String adminTokenValue, String keycloakUserId, boolean blocked) {
    try {
      listingServiceClient.setHostBlocked("Bearer " + adminTokenValue, keycloakUserId, Map.of("blocked", blocked));
      return true;
    } catch (RuntimeException ex) {
      log.error("Account {} blocked={} was saved but its listings were not updated", keycloakUserId, blocked, ex);
      return false;
    }
  }
}
