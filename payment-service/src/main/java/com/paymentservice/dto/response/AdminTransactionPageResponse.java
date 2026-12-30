package com.paymentservice.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** totalAmount and statusCounts cover the type + search filter, not the status filter. */
public record AdminTransactionPageResponse(
        List<AdminTransactionRecordResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        BigDecimal totalAmount,
        Map<String, Long> statusCounts
) {
}
