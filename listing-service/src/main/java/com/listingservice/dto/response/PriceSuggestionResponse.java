package com.listingservice.dto.response;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class PriceSuggestionResponse {

    BigDecimal predictedPrice;
    BigDecimal suggestedPrice;
    BigDecimal minPrice;
    BigDecimal maxPrice;
    String currency;
    Double mapePercent;
    String modelVersion;
    Double distCenterKm;
    String resolvedSearchArea;
    @Builder.Default
    List<String> warnings = List.of();
}
