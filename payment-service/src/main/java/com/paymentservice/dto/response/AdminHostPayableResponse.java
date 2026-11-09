package com.paymentservice.dto.response;

import lombok.Builder;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Builder
public record AdminHostPayableResponse(
        UUID id,
        UUID bookingId,
        UUID paymentId,
        UUID hostId,
        UUID payoutAccountId,
        String status,
        BigDecimal hostAmount,
        BigDecimal platformFee,
        String currency,
        LocalDateTime eligibleAt,
        LocalDateTime settledAt,
        String bankTransactionReference,
        String bankCode,
        String bankName,
        String accountNumber,
        String accountNumberMasked,
        String accountHolderName
) {}
