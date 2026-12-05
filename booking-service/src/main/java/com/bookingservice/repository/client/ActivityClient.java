package com.bookingservice.repository.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.Map;

@FeignClient(name = "activity-service", path = "/activities")
public interface ActivityClient {

    @PostMapping
    Map<String, Object> recordActivity(
            @RequestHeader("Authorization") String authorization,
            @RequestBody ActivityRecordRequest request
    );

    record ActivityRecordRequest(
            String keycloakUserId,
            String listingId,
            String eventType
    ) {
    }
}
