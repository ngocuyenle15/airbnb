package com.listingservice.dto.request;

import jakarta.validation.constraints.*;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ListingPricingRequest {
    
    @NotNull(message = "BASE_PRICE_REQUIRED")
    @DecimalMin(value = "0.0", inclusive = false, message = "BASE_PRICE_INVALID")
    @DecimalMax(value = "999999999999.99", message = "BASE_PRICE_INVALID")
    BigDecimal basePrice;
    
    @Size(min = 3, max = 3, message = "CURRENCY_INVALID")
    @Pattern(regexp = "(?i)^VND$", message = "CURRENCY_INVALID")
    String currency;
    
    @DecimalMin(value = "0.0", message = "CLEANING_FEE_INVALID")
    @DecimalMax(value = "999999999999.99", message = "CLEANING_FEE_INVALID")
    BigDecimal cleaningFee;
    
    // B3: no serviceFeePercentage here. The guest service fee is a platform setting
    // (GuestServiceFeePolicy); a value sent by the host is ignored as an unknown property.

    // 0 = no weekend price (StayPriceCalculator treats <= 0 as unset); lets the host clear it.
    @DecimalMin(value = "0.0", message = "WEEKEND_PRICE_INVALID")
    @DecimalMax(value = "999999999999.99", message = "WEEKEND_PRICE_INVALID")
    BigDecimal weekendPrice;
    
    @DecimalMin(value = "0.0", message = "WEEKLY_DISCOUNT_INVALID")
    @DecimalMax(value = "100.0", message = "WEEKLY_DISCOUNT_INVALID")
    BigDecimal weeklyDiscount;
    
    @DecimalMin(value = "0.0", message = "MONTHLY_DISCOUNT_INVALID")
    @DecimalMax(value = "100.0", message = "MONTHLY_DISCOUNT_INVALID")
    BigDecimal monthlyDiscount;
}