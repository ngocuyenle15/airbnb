package com.listingservice.service.pricing;

import com.listingservice.entity.CustomPricing;
import com.listingservice.entity.ListingPricing;
import com.listingservice.service.pricing.StayPriceCalculator.DiscountType;
import com.listingservice.service.pricing.StayPriceCalculator.StayPriceQuote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B5: the quote must honour every pricing knob the host can configure. */
class StayPriceCalculatorTest {

    // Monday
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 23);

    private static ListingPricing pricing() {
        return ListingPricing.builder()
                .basePrice(new BigDecimal("100"))
                .cleaningFee(BigDecimal.ZERO)
                .serviceFeePercentage(BigDecimal.ZERO)
                .build();
    }

    @Test
    void mondayIsMonday() {
        assertThat(MONDAY.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
    }

    @Test
    void plainBasePriceTimesNightsWhenNothingElseIsConfigured() {
        StayPriceQuote quote = StayPriceCalculator.quote(pricing(), List.of(), MONDAY, MONDAY.plusDays(3));

        assertThat(quote.nights()).isEqualTo(3);
        assertThat(quote.nightlySubtotal()).isEqualByComparingTo("300");
        assertThat(quote.discount()).isEqualByComparingTo("0");
        assertThat(quote.discountType()).isNull();
        assertThat(quote.total()).isEqualByComparingTo("300");
    }

    @Test
    void weekendPriceAppliesOnlyToFridayAndSaturdayNights() {
        ListingPricing pricing = pricing();
        pricing.setWeekendPrice(new BigDecimal("150"));

        // Thu, Fri, Sat, Sun nights
        LocalDate thursday = MONDAY.plusDays(3);
        StayPriceQuote quote = StayPriceCalculator.quote(pricing, List.of(), thursday, thursday.plusDays(4));

        assertThat(quote.nightlyPrices()).extracting(n -> n.price().toPlainString())
                .containsExactly("100.00", "150.00", "150.00", "100.00");
        assertThat(quote.nightlySubtotal()).isEqualByComparingTo("500");
    }

    @Test
    void zeroWeekendPriceMeansNotConfigured() {
        ListingPricing pricing = pricing();
        pricing.setWeekendPrice(BigDecimal.ZERO);
        LocalDate friday = MONDAY.plusDays(4);

        StayPriceQuote quote = StayPriceCalculator.quote(pricing, List.of(), friday, friday.plusDays(1));

        assertThat(quote.nightlySubtotal()).isEqualByComparingTo("100");
    }

    @Test
    void customDatePriceWinsOverWeekendAndBasePrice() {
        ListingPricing pricing = pricing();
        pricing.setWeekendPrice(new BigDecimal("150"));
        LocalDate friday = MONDAY.plusDays(4);
        List<CustomPricing> custom = List.of(
                CustomPricing.builder().date(friday).price(new BigDecimal("400")).build(),
                CustomPricing.builder().date(MONDAY).price(new BigDecimal("80")).build());

        StayPriceQuote quote = StayPriceCalculator.quote(pricing, custom, MONDAY, MONDAY.plusDays(6));

        // Mon(custom 80) Tue Wed Thu (100) Fri(custom 400) Sat(weekend 150)
        assertThat(quote.nightlyPrices()).extracting(n -> n.price().toPlainString())
                .containsExactly("80.00", "100.00", "100.00", "100.00", "400.00", "150.00");
        assertThat(quote.nightlySubtotal()).isEqualByComparingTo("930");
    }

    @Test
    void weeklyDiscountStartsAtSevenNights() {
        ListingPricing pricing = pricing();
        pricing.setWeeklyDiscount(new BigDecimal("10"));

        StayPriceQuote six = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(6));
        StayPriceQuote seven = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(7));

        assertThat(six.discountType()).isNull();
        assertThat(six.total()).isEqualByComparingTo("600");
        assertThat(seven.discountType()).isEqualTo(DiscountType.WEEKLY);
        assertThat(seven.discount()).isEqualByComparingTo("70");
        assertThat(seven.total()).isEqualByComparingTo("630");
    }

    @Test
    void monthlyDiscountReplacesWeeklyFromTwentyEightNights() {
        ListingPricing pricing = pricing();
        pricing.setWeeklyDiscount(new BigDecimal("10"));
        pricing.setMonthlyDiscount(new BigDecimal("25"));

        StayPriceQuote twentySeven = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(27));
        StayPriceQuote twentyEight = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(28));

        assertThat(twentySeven.discountType()).isEqualTo(DiscountType.WEEKLY);
        assertThat(twentyEight.discountType()).isEqualTo(DiscountType.MONTHLY);
        assertThat(twentyEight.discount()).isEqualByComparingTo("700");
        assertThat(twentyEight.total()).isEqualByComparingTo("2100");
    }

    @Test
    void monthLongStayWithoutMonthlyDiscountFallsBackToWeekly() {
        ListingPricing pricing = pricing();
        pricing.setWeeklyDiscount(new BigDecimal("10"));

        StayPriceQuote quote = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(30));

        assertThat(quote.discountType()).isEqualTo(DiscountType.WEEKLY);
        assertThat(quote.discount()).isEqualByComparingTo("300");
    }

    @Test
    void cleaningFeeIsFlatAndServiceFeeIsOnDiscountedNights() {
        ListingPricing pricing = pricing();
        pricing.setWeeklyDiscount(new BigDecimal("10"));
        pricing.setCleaningFee(new BigDecimal("50"));
        pricing.setServiceFeePercentage(new BigDecimal("10"));

        StayPriceQuote quote = StayPriceCalculator.quote(pricing, List.of(), MONDAY, MONDAY.plusDays(7));

        // nights 700 - 70 = 630; service 63; cleaning 50
        assertThat(quote.cleaningFee()).isEqualByComparingTo("50");
        assertThat(quote.serviceFee()).isEqualByComparingTo("63");
        assertThat(quote.total()).isEqualByComparingTo("743");
    }

    @Test
    void rejectsEmptyStay() {
        assertThatThrownBy(() -> StayPriceCalculator.quote(pricing(), List.of(), MONDAY, MONDAY))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
