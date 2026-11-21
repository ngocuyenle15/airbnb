package com.bookingservice.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * listing-service GET /listings/{id}/price-quote. listing-service owns the pricing rules
 * (custom date price, weekend price, weekly/monthly discount, fees) - review finding B5.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ListingPriceQuoteResponse {
    /** Sum of the nightly prices before discount. */
    private BigDecimal basePrice;
    private BigDecimal discount;
    private String discountType;
    private BigDecimal cleaningFee;
    private BigDecimal serviceFee;
    private BigDecimal totalPrice;
}
