package com.paymentservice.dto.request;

import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;

public record MarkPayoutSettledRequest(
        @NotBlank String bankTransactionReference,
        LocalDateTime settledAt,
        String note
) {}
