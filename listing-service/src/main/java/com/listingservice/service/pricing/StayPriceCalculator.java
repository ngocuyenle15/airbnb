package com.listingservice.service.pricing;

import com.listingservice.entity.CustomPricing;
import com.listingservice.entity.ListingPricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Single source of truth for pricing a stay from the host's {@link ListingPricing} configuration.
 *
 * <p>Rules (B5):
 * <ol>
 *   <li>Each night is priced by the date it starts on: a {@link CustomPricing} entry for that date
 *       wins; otherwise {@code weekendPrice} on weekend nights; otherwise {@code basePrice}.</li>
 *   <li>Weekend nights are the nights starting on FRIDAY and SATURDAY (Airbnb convention; no other
 *       definition exists in the code base or the frontend). {@code weekendPrice} null or &lt;= 0 means
 *       "not configured" (the host editor sends 0 by default).</li>
 *   <li>Length-of-stay discount on the nightly subtotal, not cumulative: {@code monthlyDiscount} for
 *       &gt;= 28 nights, otherwise {@code weeklyDiscount} for &gt;= 7 nights. A stay of &gt;= 28 nights
 *       without a monthly discount falls back to the weekly discount. Discounts are percentages
 *       (0-100, same unit as {@code serviceFeePercentage}).</li>
 *   <li>{@code cleaningFee} is a flat fee per stay; {@code serviceFeePercentage} is applied to the
 *       discounted nightly subtotal (cleaning fee excluded, same as booking-service).</li>
 *   <li>Amounts are rounded HALF_UP to 2 decimals (booking-service snapshot scale).</li>
 * </ol>
 */
public final class StayPriceCalculator {

    /** Longest stay that is priced or checked; every night is materialised, so it must be bounded. */
    public static final int MAX_STAY_NIGHTS = 366;
    public static final int WEEKLY_MIN_NIGHTS = 7;
    public static final int MONTHLY_MIN_NIGHTS = 28;
    public static final Set<DayOfWeek> WEEKEND_NIGHTS = EnumSet.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY);

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private StayPriceCalculator() {
    }

    public enum DiscountType { WEEKLY, MONTHLY }

    public record NightlyPrice(LocalDate date, BigDecimal price) {
    }

    public record StayPriceQuote(
            int nights,
            List<NightlyPrice> nightlyPrices,
            BigDecimal nightlySubtotal,
            DiscountType discountType,
            BigDecimal discount,
            BigDecimal cleaningFee,
            BigDecimal serviceFee,
            BigDecimal total
    ) {
    }

    /**
     * @param checkIn  first night (inclusive)
     * @param checkOut departure day (exclusive), must be after checkIn
     */
    public static StayPriceQuote quote(
            ListingPricing pricing,
            Collection<CustomPricing> customPrices,
            LocalDate checkIn,
            LocalDate checkOut
    ) {
        Objects.requireNonNull(checkIn, "checkIn");
        Objects.requireNonNull(checkOut, "checkOut");
        if (!checkOut.isAfter(checkIn)) {
            throw new IllegalArgumentException("checkOut must be after checkIn");
        }
        if (exceedsMaxStay(checkIn, checkOut)) {
            throw new IllegalArgumentException("stay must not exceed " + MAX_STAY_NIGHTS + " nights");
        }

        BigDecimal basePrice = positiveOrNull(pricing == null ? null : pricing.getBasePrice());
        BigDecimal weekendPrice = positiveOrNull(pricing == null ? null : pricing.getWeekendPrice());
        Map<LocalDate, BigDecimal> customByDate = customPricesByDate(customPrices);

        List<NightlyPrice> nightlyPrices = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        for (LocalDate night = checkIn; night.isBefore(checkOut); night = night.plusDays(1)) {
            BigDecimal price = nightlyPrice(night, customByDate, weekendPrice, basePrice);
            nightlyPrices.add(new NightlyPrice(night, money(price)));
            subtotal = subtotal.add(price);
        }
        subtotal = money(subtotal);
        int nights = nightlyPrices.size();

        DiscountType discountType = null;
        BigDecimal discountPercentage = null;
        BigDecimal monthly = positiveOrNull(pricing == null ? null : pricing.getMonthlyDiscount());
        BigDecimal weekly = positiveOrNull(pricing == null ? null : pricing.getWeeklyDiscount());
        if (nights >= MONTHLY_MIN_NIGHTS && monthly != null) {
            discountType = DiscountType.MONTHLY;
            discountPercentage = monthly;
        } else if (nights >= WEEKLY_MIN_NIGHTS && weekly != null) {
            discountType = DiscountType.WEEKLY;
            discountPercentage = weekly;
        }
        BigDecimal discount = discountPercentage == null
                ? money(BigDecimal.ZERO)
                : percentageOf(subtotal, discountPercentage.min(HUNDRED));
        BigDecimal accommodation = subtotal.subtract(discount);

        BigDecimal cleaningFee = money(nonNegative(pricing == null ? null : pricing.getCleaningFee()));
        BigDecimal serviceFeePercentage = nonNegative(pricing == null ? null : pricing.getServiceFeePercentage());
        BigDecimal serviceFee = percentageOf(accommodation, serviceFeePercentage);
        BigDecimal total = money(accommodation.add(cleaningFee).add(serviceFee));

        return new StayPriceQuote(
                nights,
                List.copyOf(nightlyPrices),
                subtotal,
                discountType,
                discount,
                cleaningFee,
                serviceFee,
                total
        );
    }

    public static boolean exceedsMaxStay(LocalDate checkIn, LocalDate checkOut) {
        return ChronoUnit.DAYS.between(checkIn, checkOut) > MAX_STAY_NIGHTS;
    }

    private static BigDecimal nightlyPrice(
            LocalDate night,
            Map<LocalDate, BigDecimal> customByDate,
            BigDecimal weekendPrice,
            BigDecimal basePrice
    ) {
        BigDecimal custom = customByDate.get(night);
        if (custom != null) {
            return custom;
        }
        if (weekendPrice != null && WEEKEND_NIGHTS.contains(night.getDayOfWeek())) {
            return weekendPrice;
        }
        return basePrice != null ? basePrice : BigDecimal.ZERO;
    }

    private static Map<LocalDate, BigDecimal> customPricesByDate(Collection<CustomPricing> customPrices) {
        Map<LocalDate, BigDecimal> byDate = new HashMap<>();
        if (customPrices == null) {
            return byDate;
        }
        for (CustomPricing customPrice : customPrices) {
            if (customPrice == null || customPrice.getDate() == null) {
                continue;
            }
            BigDecimal price = positiveOrNull(customPrice.getPrice());
            if (price != null) {
                byDate.put(customPrice.getDate(), price);
            }
        }
        return byDate;
    }

    private static BigDecimal percentageOf(BigDecimal amount, BigDecimal percentage) {
        return money(amount.multiply(percentage).divide(HUNDRED, 10, RoundingMode.HALF_UP));
    }

    private static BigDecimal positiveOrNull(BigDecimal value) {
        return value != null && value.signum() > 0 ? value : null;
    }

    private static BigDecimal nonNegative(BigDecimal value) {
        return value != null && value.signum() > 0 ? value : BigDecimal.ZERO;
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
