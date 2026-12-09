package com.userservice.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record HostPayoutAccountRequest(
        @NotBlank @Size(max = 30) String bankCode,
        @NotBlank @Size(max = 120) String bankName,
        @NotBlank @Pattern(regexp = "[0-9]{6,20}") String accountNumber,
        @NotBlank @Size(max = 150) String accountHolderName,
        Boolean isDefault
) {}
