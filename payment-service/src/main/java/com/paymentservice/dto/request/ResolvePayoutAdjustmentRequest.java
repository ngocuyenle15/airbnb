package com.paymentservice.dto.request;

import jakarta.validation.constraints.NotBlank;

public record ResolvePayoutAdjustmentRequest(
        @NotBlank String note
) {}
