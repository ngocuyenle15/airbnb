package com.paymentservice.repository.client;

import com.paymentservice.dto.ApiResponse;
import com.paymentservice.dto.response.HostPayoutAccountResponse;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "user-service", path = "/users")
public interface UserClient {
    @GetMapping(value = "/host-payout-accounts/{hostId}/default")
    ApiResponse<HostPayoutAccountResponse> getDefaultPayoutAccount(
            @RequestHeader("Authorization") String authorization,
            @PathVariable UUID hostId);

    @GetMapping(value = "/host-payout-accounts/account/{accountId}")
    ApiResponse<HostPayoutAccountResponse> getPayoutAccount(
            @RequestHeader("Authorization") String authorization,
            @PathVariable UUID accountId);
}
