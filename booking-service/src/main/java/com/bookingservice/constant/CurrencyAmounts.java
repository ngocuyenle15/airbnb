package com.bookingservice.constant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Locale;

/**
 * Money amounts that are actually transferred must be expressed in the currency's smallest unit
 * (VND: 0 decimals, USD: 2). Review finding B1: a MODERATE cancellation produced 750000.50 VND and
 * payment-service rejected it with longValueExact(), so the guest could not cancel.
 */
public final class CurrencyAmounts {

    private CurrencyAmounts() {
    }

    public static int fractionDigits(String currencyCode) {
        String code = currencyCode == null || currencyCode.isBlank() ? "VND" : currencyCode.trim().toUpperCase(Locale.ROOT);
        int digits = Currency.getInstance(code).getDefaultFractionDigits();
        return Math.max(digits, 0);
    }

    /** Rounds a refund to the currency's smallest unit, half-up, never below zero. */
    public static BigDecimal roundRefund(BigDecimal amount, String currencyCode) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount.max(BigDecimal.ZERO);
        return value.setScale(fractionDigits(currencyCode), RoundingMode.HALF_UP);
    }

    /** True when the amount has no digits below the currency's smallest unit. */
    public static boolean isWholeUnits(BigDecimal amount, String currencyCode) {
        return amount.stripTrailingZeros().scale() <= fractionDigits(currencyCode);
    }
}
