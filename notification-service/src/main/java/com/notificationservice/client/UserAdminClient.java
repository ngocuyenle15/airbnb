package com.notificationservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.List;

@FeignClient(name = "user-service", path = "/users")
public interface UserAdminClient {

    @GetMapping("/admin/users/internal/admin-ids")
    AdminIdsResponse getActiveAdminIds(@RequestHeader("Authorization") String authorization);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AdminIdsResponse(boolean success, String message, List<String> data) {
    }
}
