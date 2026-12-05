package com.notificationservice.service;

import com.notificationservice.client.UserAdminClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminRecipientDirectory {
    private static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private final UserAdminClient userAdminClient;
    private final ServiceTokenProvider serviceTokenProvider;

    private volatile List<String> cachedAdminIds = List.of();
    private volatile Instant cacheExpiresAt = Instant.EPOCH;

    public List<String> getActiveAdminIds() {
        Instant now = Instant.now();
        if (now.isBefore(cacheExpiresAt) && !cachedAdminIds.isEmpty()) {
            return cachedAdminIds;
        }
        synchronized (this) {
            now = Instant.now();
            if (now.isBefore(cacheExpiresAt) && !cachedAdminIds.isEmpty()) {
                return cachedAdminIds;
            }
            try {
                String bearer = serviceTokenProvider.bearerToken();
                if (bearer == null || bearer.isBlank()) {
                    if (!cachedAdminIds.isEmpty()) {
                        return cachedAdminIds;
                    }
                    throw new IllegalStateException("Service token unavailable for admin recipient lookup");
                }
                UserAdminClient.AdminIdsResponse response = userAdminClient.getActiveAdminIds(bearer);
                List<String> ids = response != null && response.data() != null
                        ? response.data().stream()
                        .filter(id -> id != null && !id.isBlank())
                        .map(String::trim)
                        .distinct()
                        .toList()
                        : List.of();
                this.cachedAdminIds = ids;
                this.cacheExpiresAt = now.plus(CACHE_TTL);
                return ids;
            } catch (RuntimeException ex) {
                if (!cachedAdminIds.isEmpty()) {
                    log.warn("Failed to refresh active admin recipient IDs from user-service; using cached list (size={})",
                            cachedAdminIds.size(), ex);
                    return cachedAdminIds;
                }
                throw ex;
            }
        }
    }
}
