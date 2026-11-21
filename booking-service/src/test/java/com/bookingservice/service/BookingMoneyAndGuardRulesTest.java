package com.bookingservice.service;

import com.bookingservice.constant.CurrencyAmounts;
import com.bookingservice.dto.request.CreateBookingRequest;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.BookingCancellationQuoteRepository;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.HostCancellationQuoteRepository;
import com.bookingservice.repository.client.ListingClient;

import com.bookingservice.repository.client.RatingClient;
import com.bookingservice.repository.client.UserClient;
import com.bookingservice.security.ServiceTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Review findings B1 (refund decimals), B9 (past check-in), B10 (unbounded unpaid holds). */
class BookingMoneyAndGuardRulesTest {

    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID LISTING_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private BookingRepository bookingRepository;
    private ListingClient listingClient;
    private BookingService bookingService;

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        listingClient = mock(ListingClient.class);
        bookingService = new BookingService(
                bookingRepository,
                mock(BookingCancellationQuoteRepository.class),
                mock(BookingComplaintRepository.class),
                mock(HostCancellationQuoteRepository.class),
                listingClient,
                mock(RatingClient.class),
                mock(UserClient.class),
                mock(HostPenaltyService.class),
                mock(NotificationEventPublisher.class),
                mock(TransactionTemplate.class),
                mock(ServiceTokenProvider.class),
                mock(RefundOutboxService.class));
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(GUEST_ID.toString())
                .claim("realm_access", Map.of("roles", List.of("USER"))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private CreateBookingRequest request(LocalDate checkIn) {
        return CreateBookingRequest.builder()
                .roomId(LISTING_ID).checkInDate(checkIn).checkOutDate(checkIn.plusDays(2))
                .currency("VND").numberOfAdults(1).build();
    }

    // ---------- B9 ----------

    @Test
    void rejectsCheckInBeforeTodayInBusinessZone() {
        LocalDate yesterday = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusDays(1);
        assertThatThrownBy(() -> bookingService.createBooking(request(yesterday)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Check-in date must be today or later");
        verifyNoInteractions(listingClient);
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    @Test
    void businessZoneIsHoChiMinhNotTheJvmDefault() {
        assertThat(BookingService.BUSINESS_ZONE).isEqualTo(ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    // ---------- B10 ----------

    @Test
    void rejectsWhenGuestAlreadyHoldsMaxUnpaidBookings() {
        when(bookingRepository.countByGuestIdAndStatusAndExpiresAtAfter(eq(GUEST_ID), eq(BookingStatus.PENDING_PAYMENT), any(LocalDateTime.class)))
                .thenReturn((long) BookingService.MAX_PENDING_BOOKINGS_PER_GUEST);
        LocalDate future = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(10);
        assertThatThrownBy(() -> bookingService.createBooking(request(future)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Too many unpaid bookings");
        verifyNoInteractions(listingClient);
    }

    @Test
    void limitIsSmall() {
        assertThat(BookingService.MAX_PENDING_BOOKINGS_PER_GUEST).isBetween(1, 5);
    }

    // ---------- B8 ----------

    private Booking stay(BookingStatus status) {
        Booking booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setStatus(status);
        booking.setGuestId(GUEST_ID);
        booking.setHostId(UUID.randomUUID());
        booking.setListingId(LISTING_ID);
        booking.setCheckInDate(LocalDate.of(2026, 11, 20));
        booking.setCheckOutDate(LocalDate.of(2026, 11, 21));
        booking.setCurrency("VND");
        booking.setTotalPrice(1_000_000L);
        return booking;
    }

    @Test
    void stayLifecycleAdvancesByTimeAndStampsTimestamps() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 21, 15, 0);
        Booking arriving = stay(BookingStatus.CONFIRMED);
        Booking leaving = stay(BookingStatus.CHECKED_IN);
        Booking done = stay(BookingStatus.CHECKED_OUT);
        when(bookingRepository.findDueForCheckInForUpdate(eq(now), eq(now.toLocalDate()), any())).thenReturn(List.of(arriving));
        when(bookingRepository.findDueForCheckOutForUpdate(eq(now), eq(now.toLocalDate()), any())).thenReturn(List.of(leaving));
        when(bookingRepository.findDueForCompletionForUpdate(eq(now.minusHours(24)), any())).thenReturn(List.of(done));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(bookingService.advanceStayLifecycle(now)).isEqualTo(3);
        assertThat(arriving.getStatus()).isEqualTo(BookingStatus.CHECKED_IN);
        assertThat(arriving.getCheckedInAt()).isEqualTo(now);
        assertThat(leaving.getStatus()).isEqualTo(BookingStatus.CHECKED_OUT);
        assertThat(leaving.getCheckedOutAt()).isEqualTo(now);
        assertThat(done.getStatus()).isEqualTo(BookingStatus.COMPLETED);
        assertThat(done.getCompletedAt()).isEqualTo(now);
    }

    @Test
    void finishedStayCanNoLongerBeCancelledByAdmin() throws Exception {
        Method transition = BookingService.class.getDeclaredMethod("validateStatusTransition", BookingStatus.class, BookingStatus.class);
        transition.setAccessible(true);
        for (BookingStatus finished : List.of(BookingStatus.CHECKED_OUT, BookingStatus.COMPLETED)) {
            assertThatThrownBy(() -> {
                try {
                    transition.invoke(bookingService, finished, BookingStatus.CANCELLED_BY_ADMIN);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
            }).isInstanceOf(BusinessException.class);
        }
    }

    // ---------- K3 ----------

    @Test
    void adminTextSearchUsesBoundedQueryNotWholeTable() {
        Jwt admin = Jwt.withTokenValue("token").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("realm_access", Map.of("roles", List.of("ADMIN"))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(admin, null));
        when(bookingRepository.findReservationsForDashboardBounded(any(), eq(false), any(), eq(false), any(), eq(true),
                any(), eq(false), any(), eq(false), any())).thenReturn(List.of());

        bookingService.getAdminReservations(List.of(BookingStatus.CONFIRMED), "nguyen", null, null,
                null, null, null, null, 0, 25);

        org.mockito.ArgumentCaptor<org.springframework.data.domain.Pageable> page =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        verify(bookingRepository).findReservationsForDashboardBounded(any(), eq(false), any(), eq(false), any(), eq(true),
                any(), eq(false), any(), eq(false), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(BookingService.ADMIN_TEXT_SEARCH_MAX_CANDIDATES);
        verify(bookingRepository, never()).findReservationsForDashboard(any(), any(Boolean.class), any(), any(Boolean.class),
                any(), any(Boolean.class), any(), any(Boolean.class), any(), any(Boolean.class));
    }

    // ---------- B1 ----------

    private BigDecimal refundFor(Booking booking, String policy) throws Exception {
        Method method = BookingService.class.getDeclaredMethod("calculateGuestRefund", Booking.class, String.class, LocalDateTime.class);
        method.setAccessible(true);
        Object breakdown = method.invoke(bookingService, booking, policy, LocalDateTime.now());
        Method refundAmount = breakdown.getClass().getDeclaredMethod("refundAmount");
        refundAmount.setAccessible(true);
        return (BigDecimal) refundAmount.invoke(breakdown);
    }

    private Booking vndBooking(long accommodation) {
        Booking booking = new Booking();
        booking.setCurrency("VND");
        booking.setAccommodationSubtotal(BigDecimal.valueOf(accommodation));
        booking.setCleaningFee(BigDecimal.ZERO);
        booking.setServiceFee(BigDecimal.ZERO);
        booking.setTaxes(BigDecimal.ZERO);
        booking.setTotalPrice(accommodation);
        booking.setNightlyPrice(BigDecimal.valueOf(accommodation));
        booking.setTotalNights(1);
        // 3 days ahead: MODERATE refunds 50% of accommodation
        booking.setCheckInDate(LocalDate.now().plusDays(3));
        return booking;
    }

    @Test
    void moderateHalfRefundOfOddVndAmountIsAWholeDong() throws Exception {
        // The exact question from the review: 1,500,001 VND under MODERATE.
        BigDecimal refund = refundFor(vndBooking(1_500_001L), "MODERATE");
        assertThat(refund).isEqualByComparingTo("750001");
        assertThat(refund.scale()).isZero();
        // what payment-service does with it (RefundService:366) must not throw
        assertThat(refund.longValueExact()).isEqualTo(750_001L);
    }

    @Test
    void refundNeverExceedsWhatWasPaid() throws Exception {
        assertThat(refundFor(vndBooking(1L), "MODERATE")).isLessThanOrEqualTo(BigDecimal.ONE);
        assertThat(refundFor(vndBooking(1_500_001L), "FLEXIBLE")).isEqualByComparingTo("1500001");
    }

    @Test
    void currencyAmountsUseIsoMinorUnits() {
        assertThat(CurrencyAmounts.fractionDigits("VND")).isZero();
        assertThat(CurrencyAmounts.fractionDigits("usd")).isEqualTo(2);
        assertThat(CurrencyAmounts.fractionDigits(null)).isZero();
        assertThat(CurrencyAmounts.roundRefund(new BigDecimal("10.005"), "USD")).isEqualByComparingTo("10.01");
        assertThat(CurrencyAmounts.roundRefund(new BigDecimal("-5"), "VND")).isEqualByComparingTo("0");
        assertThat(CurrencyAmounts.isWholeUnits(new BigDecimal("1000.50"), "VND")).isFalse();
        assertThat(CurrencyAmounts.isWholeUnits(new BigDecimal("1000.00"), "VND")).isTrue();
        assertThat(CurrencyAmounts.isWholeUnits(new BigDecimal("10.25"), "USD")).isTrue();
    }
}
