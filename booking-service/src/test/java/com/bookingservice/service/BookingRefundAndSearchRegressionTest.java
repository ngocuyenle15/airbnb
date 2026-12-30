package com.bookingservice.service;

import com.bookingservice.constant.TextLimits;
import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.request.AdminComplaintDecisionRequest;
import com.bookingservice.dto.request.AdminForceCancelRequest;
import com.bookingservice.dto.request.AdminListingStatusRequest;
import com.bookingservice.dto.request.BatchPublicUserProfileRequest;
import com.bookingservice.dto.request.ConfirmCancellationQuoteRequest;
import com.bookingservice.dto.request.ConfirmHostCancellationQuoteRequest;
import com.bookingservice.dto.request.ListingBatchRequest;
import com.bookingservice.dto.request.ListingSuspensionRequest;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.dto.response.PublicUserResponse;
import com.bookingservice.entity.AdminComplaintDecision;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingCancellationQuote;
import com.bookingservice.entity.BookingComplaint;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.entity.ComplaintStatus;
import com.bookingservice.entity.ComplaintType;
import com.bookingservice.entity.HostCancellationQuote;
import com.bookingservice.entity.HostCancellationReasonCode;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.BookingCancellationQuoteRepository;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.HostCancellationQuoteRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.repository.client.RatingClient;
import com.bookingservice.repository.client.UserClient;
import com.bookingservice.security.ServiceTokenProvider;
import com.bookingservice.service.RefundOutboxService.RefundOverview;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BOOK-04, BOOK-05, BOOK-06, BOOK-07 and the booking side of contracts C1, C3, C6, C14. */
class BookingRefundAndSearchRegressionTest {
    private static final UUID GUEST_ID = UUID.randomUUID();
    private static final UUID HOST_ID = UUID.randomUUID();
    private static final UUID LISTING_ID = UUID.randomUUID();

    private final BookingRepository bookingRepository = mock(BookingRepository.class);
    private final BookingCancellationQuoteRepository guestQuotes = mock(BookingCancellationQuoteRepository.class);
    private final HostCancellationQuoteRepository hostQuotes = mock(HostCancellationQuoteRepository.class);
    private final BookingComplaintRepository complaints = mock(BookingComplaintRepository.class);
    private final ListingClient listingClient = mock(ListingClient.class);
    private final UserClient userClient = mock(UserClient.class);
    private final NotificationEventPublisher publisher = mock(NotificationEventPublisher.class);
    private final TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
    private final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
    private final RefundOutboxService outbox = mock(RefundOutboxService.class);
    private final HostPenaltyService penalties = mock(HostPenaltyService.class);

    private BookingService bookingService;
    private ComplaintService complaintService;

    @BeforeEach
    void setUp() {
        bookingService = new BookingService(bookingRepository, guestQuotes, complaints, hostQuotes, listingClient,
                mock(RatingClient.class), userClient, penalties, publisher, transactionTemplate, tokens, outbox);
        complaintService = new ComplaintService(complaints, bookingRepository, listingClient, publisher, outbox, tokens);
        when(tokens.bearerToken()).thenReturn("Bearer service");
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(hostQuotes.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(complaints.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(transactionTemplate.execute(any(TransactionCallback.class)))
                .thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void login(UUID subject, String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(subject.toString())
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    private Booking paid(BookingStatus status) {
        Booking booking = Booking.builder().bookingId(UUID.randomUUID()).listingId(LISTING_ID).guestId(GUEST_ID)
                .hostId(HOST_ID).checkInDate(LocalDate.now().plusDays(10)).checkOutDate(LocalDate.now().plusDays(12))
                .totalPrice(1_150_000L).accommodationSubtotal(new BigDecimal("1000000"))
                .serviceFee(new BigDecimal("100000")).taxes(new BigDecimal("50000"))
                .currency("VND").status(status).paymentIntentId("VNP1").paidAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).build();
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(bookingRepository.findById(booking.getBookingId())).thenReturn(Optional.of(booking));
        return booking;
    }

    private void verifyRefund(Booking booking, String amount, String fee) {
        ArgumentCaptor<BigDecimal> amounts = ArgumentCaptor.forClass(BigDecimal.class);
        ArgumentCaptor<BigDecimal> fees = ArgumentCaptor.forClass(BigDecimal.class);
        verify(outbox).enqueue(eq(booking.getBookingId()), amounts.capture(), fees.capture(), any(), any(), any(), any());
        assertThat(amounts.getValue()).isEqualByComparingTo(amount);
        assertThat(fees.getValue()).isEqualByComparingTo(fee);
    }

    // ---------- C1 ----------

    @ParameterizedTest
    @CsvSource({"100000,50000,1150000,150000", "0,0,500000,0"})
    void guestCancellationSendsTheFeePartOfTheQuote(String serviceFee, String taxes, String amount, String fee) {
        login(GUEST_ID, "GUEST");
        Booking booking = paid(BookingStatus.CONFIRMED);
        UUID quoteId = UUID.randomUUID();
        when(guestQuotes.findByQuoteIdAndBookingIdForUpdate(quoteId, booking.getBookingId())).thenReturn(Optional.of(
                BookingCancellationQuote.builder().quoteId(quoteId).guestId(GUEST_ID)
                        .serviceFeeRefund(new BigDecimal(serviceFee)).taxesRefund(new BigDecimal(taxes))
                        .refundAmount(new BigDecimal(amount))
                        .expiresAt(LocalDateTime.now(BookingService.BUSINESS_ZONE).plusMinutes(5)).build()));
        when(outbox.hasUnsentRefund(booking.getBookingId())).thenReturn(true);
        ConfirmCancellationQuoteRequest request = new ConfirmCancellationQuoteRequest();
        request.setQuoteId(quoteId);

        var response = bookingService.confirmGuestCancellationQuote(booking.getBookingId(), request);

        verifyRefund(booking, amount, fee);
        assertThat(response.isHasUnsentRefund()).isTrue();
    }

    @Test
    void hostCancellationSendsTheFullFeeAndKeepsAnExistingSuspension() {
        login(HOST_ID, "HOST");
        Booking booking = paid(BookingStatus.CONFIRMED);
        UUID quoteId = UUID.randomUUID();
        LocalDateTime until = LocalDateTime.of(2027, 1, 6, 10, 15, 30, 123_000_000);
        when(hostQuotes.findByQuoteIdAndBookingIdForUpdate(quoteId, booking.getBookingId())).thenReturn(Optional.of(
                HostCancellationQuote.builder().quoteId(quoteId).hostId(HOST_ID).listingId(LISTING_ID)
                        .reasonCode(HostCancellationReasonCode.values()[0]).penaltyPoints(1)
                        .guestRefundAmount(new BigDecimal("1150000")).willSuspendListing(true).listingSuspendedUntil(until)
                        .expiresAt(LocalDateTime.now(BookingService.BUSINESS_ZONE).plusMinutes(5)).build()));
        ConfirmHostCancellationQuoteRequest request = new ConfirmHostCancellationQuoteRequest();
        request.setQuoteId(quoteId);
        request.setReason("r".repeat(500));

        bookingService.confirmHostCancellationQuote(booking.getBookingId(), request);

        verifyRefund(booking, "1150000", "150000");
        assertThat(booking.getCancellationReason()).hasSize(500);
        ArgumentCaptor<ListingSuspensionRequest> suspension = ArgumentCaptor.forClass(ListingSuspensionRequest.class);
        verify(listingClient).suspendListing(any(), eq(LISTING_ID), suspension.capture());
        assertThat(suspension.getValue().getOverrideExisting()).isFalse();
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.captor();
        verify(publisher).publish(eq("LISTING_SUSPENDED"), eq(HOST_ID), eq("HOST"), payload.capture());
        assertThat(payload.getValue()).containsEntry("suspendedUntil", "2027-01-06T10:15:30");
        assertThat(payload.getValue().get("suspendedAt")).isInstanceOf(String.class);
    }

    @ParameterizedTest
    @CsvSource({"1150000,150000", "1000000,0"})
    void forceCancelReturnsTheFeeOnlyOnFullRefundAndAcceptsLongNotes(String amount, String fee) {
        login(UUID.randomUUID(), "ADMIN");
        Booking booking = paid(BookingStatus.CONFIRMED);
        AdminForceCancelRequest request = new AdminForceCancelRequest();
        request.setReason("r".repeat(200));
        request.setAdminNote("n".repeat(2000));
        request.setRefundAmount(new BigDecimal(amount));

        complaintService.forceCancelBooking(booking.getBookingId(), request);

        verifyRefund(booking, amount, fee);
        assertThat(booking.getCancellationReason()).hasSize(500);
    }

    @Test
    void complaintFullRefundAfterAPartialOneReturnsTheWholeFee() {
        login(UUID.randomUUID(), "ADMIN");
        Booking booking = paid(BookingStatus.CHECKED_IN);
        when(outbox.sumActiveRefundAmountByBookingId(booking.getBookingId())).thenReturn(new BigDecimal("150000"));
        BookingComplaint complaint = complaint(booking);

        complaintService.decideComplaint(complaint.getComplaintId(), decision(AdminComplaintDecision.FULL_REFUND));

        verifyRefund(booking, "1000000", "150000");
        assertThat(booking.getCancellationReason()).hasSize(500);
    }

    // ---------- C6 / C14 ----------

    @Test
    void onlyTheDirectAdminSuspensionOverridesARunningOne() {
        login(UUID.randomUUID(), "ADMIN");
        AdminListingStatusRequest admin = new AdminListingStatusRequest();
        admin.setReason("policy");
        admin.setSuspendedUntil(LocalDateTime.of(2027, 3, 1, 9, 5));
        complaintService.suspendListing(LISTING_ID, admin);
        BookingComplaint complaint = complaint(paid(BookingStatus.CHECKED_IN));
        complaintService.decideComplaint(complaint.getComplaintId(), decision(AdminComplaintDecision.SUSPEND_LISTING));

        ArgumentCaptor<ListingSuspensionRequest> requests = ArgumentCaptor.forClass(ListingSuspensionRequest.class);
        verify(listingClient, org.mockito.Mockito.times(2)).suspendListing(any(), any(), requests.capture());
        assertThat(requests.getAllValues()).extracting(ListingSuspensionRequest::getOverrideExisting)
                .containsExactly(true, false);
        ArgumentCaptor<Map<String, Object>> payloads = ArgumentCaptor.captor();
        verify(publisher, atLeastOnce()).publishToRole(eq("LISTING_SUSPENDED"), eq("ADMIN"), payloads.capture());
        assertThat(payloads.getAllValues().getFirst()).containsEntry("suspendedUntil", "2027-03-01T09:05:00");
    }

    private BookingComplaint complaint(Booking booking) {
        BookingComplaint complaint = BookingComplaint.builder().complaintId(UUID.randomUUID())
                .bookingId(booking.getBookingId()).guestId(GUEST_ID).hostId(HOST_ID).listingId(LISTING_ID)
                .type(ComplaintType.SAFETY_ISSUE).status(ComplaintStatus.ESCALATED_TO_ADMIN).build();
        when(complaints.findByIdForUpdate(complaint.getComplaintId())).thenReturn(Optional.of(complaint));
        return complaint;
    }

    private AdminComplaintDecisionRequest decision(AdminComplaintDecision decision) {
        AdminComplaintDecisionRequest request = new AdminComplaintDecisionRequest();
        request.setDecision(decision);
        request.setAdminNote("n".repeat(2000));
        return request;
    }

    // ---------- BOOK-07 ----------

    @ParameterizedTest
    @CsvSource({"NONE,0,NOT_REFUNDED", "PENDING,0,REFUND_PENDING", "FAILED,0,REFUND_FAILED",
            "COMPLETED,1150000,REFUNDED", "COMPLETED,500000,PARTIALLY_REFUNDED"})
    void cancelledTripShowsTheRealRefundState(String refundStatus, String refunded, String expected) {
        Booking booking = paid(BookingStatus.CANCELLED_BY_GUEST);
        when(outbox.getRefundOverview(booking.getBookingId()))
                .thenReturn(new RefundOverview(refundStatus, new BigDecimal("1150000"), new BigDecimal(refunded)));

        login(GUEST_ID, "GUEST");
        var payment = bookingService.getMyBookingDetail(booking.getBookingId()).getPayment();
        assertThat(payment.getPaymentStatus()).isEqualTo(expected);
        assertThat(payment.getRefundStatus()).isEqualTo(refundStatus);
        assertThat(payment.getRefundedAmount()).isEqualByComparingTo(refunded);
        assertThat(payment.getRefundRequestedAmount()).isEqualByComparingTo("1150000");

        login(HOST_ID, "HOST");
        assertThat(bookingService.getReservationDetail(booking.getBookingId()).getPayment().getPaymentStatus())
                .isEqualTo(expected);
    }

    // ---------- BOOK-04 ----------

    private List<Booking> manyBookings(int count) {
        List<Booking> bookings = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Booking booking = paid(BookingStatus.CONFIRMED);
            booking.setGuestId(UUID.randomUUID());
            booking.setHostId(HOST_ID);
            booking.setListingId(UUID.randomUUID());
            bookings.add(booking);
        }
        return bookings;
    }

    private void stubBatches(String nguyenId) {
        when(userClient.getPublicUsers(any())).thenAnswer(invocation -> {
            List<String> ids = ((BatchPublicUserProfileRequest) invocation.getArgument(0)).keycloakUserIds();
            if (ids.size() > 100) {
                throw BusinessException.badRequest("size must be between 1 and 100");
            }
            return ids.stream().map(id -> PublicUserResponse.builder().keycloakUserId(id)
                    .fullName(id.equals(nguyenId) ? "Nguyen Van A" : "Someone").build()).toList();
        });
        when(listingClient.getListingsByIds(any(), any())).thenAnswer(invocation -> {
            List<UUID> ids = ((ListingBatchRequest) invocation.getArgument(1)).listingIds();
            if (ids.size() > 100) {
                throw BusinessException.badRequest("size must be between 1 and 100");
            }
            return ApiResponse.<List<ListingResponse>>builder().data(ids.stream()
                    .map(id -> ListingResponse.builder().listingId(id).title("Villa").build()).toList()).build();
        });
    }

    @Test
    void adminNameSearchWorksWithMoreThanOneBatchOfUsers() {
        login(UUID.randomUUID(), "ADMIN");
        List<Booking> bookings = manyBookings(250);
        stubBatches(bookings.get(240).getGuestId().toString());
        when(bookingRepository.findReservationsForDashboardBounded(any(), anyBoolean(), any(), anyBoolean(), any(),
                anyBoolean(), any(), anyBoolean(), any(), anyBoolean(), any())).thenReturn(bookings);

        var found = bookingService.getAdminReservations(null, null, null, null, "nguyen", null, null, null, 0, 25);

        assertThat(found).singleElement()
                .satisfies(row -> assertThat(row.getBookingId()).isEqualTo(bookings.get(240).getBookingId()));
        assertThat(found.getFirst().getListingTitle()).isEqualTo("Villa");
    }

    @Test
    void hostSearchWorksWithMoreThanOneBatchAndSearchFailureIs503() {
        login(HOST_ID, "HOST");
        List<Booking> bookings = manyBookings(150);
        stubBatches(bookings.get(140).getGuestId().toString());
        when(bookingRepository.findReservationsForDashboard(any(), anyBoolean(), any(), anyBoolean(), any(),
                anyBoolean(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(bookings);

        assertThat(bookingService.getHostReservations(null, null, "nguyen", null, null, 0, 8).getTotalElements()).isEqualTo(1);

        doThrow(BusinessException.downstream("down")).when(userClient).getPublicUsers(any());
        assertThatThrownBy(() -> bookingService.getHostReservations(null, null, "nguyen", null, null, 0, 8))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    // ---------- BOOK-05 ----------

    @Test
    void truncateNeverSplitsASurrogatePair() {
        assertThat(TextLimits.truncate("a".repeat(499) + "\uD83D\uDE00", 500)).isEqualTo("a".repeat(499));
        assertThat(TextLimits.truncate("short", 500)).isEqualTo("short");
        assertThat(TextLimits.truncate(null, 500)).isNull();
    }
}
