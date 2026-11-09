package com.userservice.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record HostPayoutAccountRequest(
        @NotBlank String bankCode,
        @NotBlank String bankName,
        @NotBlank @Pattern(regexp = "[0-9]{6,20}") String accountNumber,
        @NotBlank String accountHolderName,
        Boolean isDefault
) {}
