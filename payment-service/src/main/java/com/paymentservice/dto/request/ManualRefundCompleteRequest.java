package com.paymentservice.dto.request;

import jakarta.validation.constraints.NotBlank;

public record ManualRefundCompleteRequest(
        @NotBlank String externalReference,
        String note
) {}
