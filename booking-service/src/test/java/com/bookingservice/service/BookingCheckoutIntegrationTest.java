package com.bookingservice.service;

import com.bookingservice.constant.ListingStatus;
import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.response.ListingAvailabilityCheckResponse;
import com.bookingservice.dto.response.ListingPriceQuoteResponse;
import com.bookingservice.dto.response.ListingPricingResponse;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.RefundOutboxRepository;
import com.bookingservice.repository.client.ListingClient;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BOOK-01, BOOK-03, C2, C3 and C5 against real transactions (H2) and the full web stack. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:checkout;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=2000",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Timeout(60)
public class BookingCheckoutIntegrationTest {
    @Autowired MockMvc mockMvc;
    @Autowired BookingRepository bookings;
    @Autowired RefundOutboxRepository refunds;
    @Autowired HikariDataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ListingClient listingClient;
    @MockitoBean NotificationEventPublisher publisher;

    private final UUID guestId = UUID.randomUUID();
    private final UUID listingId = UUID.randomUUID();
    private final LocalDate checkIn = LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(20);
    private final List<Integer> connectionsHeldDuringHttp = java.util.Collections.synchronizedList(new ArrayList<>());

    /** H2 has no advisory locks; the row and unique-key behaviour under test does not depend on them. */
    public static int hashtext(String value) {
        return value.hashCode();
    }

    public static boolean tryLock(int key) {
        return true;
    }

    public static Integer lock(int key) {
        return null;
    }

    @BeforeEach
    void setUp() {
        String type = getClass().getName();
        jdbc.execute("CREATE ALIAS IF NOT EXISTS hashtext FOR '" + type + ".hashtext'");
        jdbc.execute("CREATE ALIAS IF NOT EXISTS pg_try_advisory_xact_lock FOR '" + type + ".tryLock'");
        jdbc.execute("CREATE ALIAS IF NOT EXISTS pg_advisory_xact_lock FOR '" + type + ".lock'");
        when(listingClient.getListingById(any(), eq(listingId))).thenAnswer(invocation -> http(
                ApiResponse.<ListingResponse>builder().data(ListingResponse.builder().listingId(listingId)
                        .hostId(UUID.randomUUID().toString()).status(ListingStatus.ACTIVE).maxGuests(4)
                        .pricing(ListingPricingResponse.builder().basePrice(new BigDecimal("500000")).currency("VND").build())
                        .build()).build()));
        when(listingClient.checkBookableAvailability(any(), eq(listingId), any(), any())).thenAnswer(invocation -> http(
                ApiResponse.<ListingAvailabilityCheckResponse>builder()
                        .data(ListingAvailabilityCheckResponse.builder().available(true).build()).build()));
        when(listingClient.getPriceQuote(any(), eq(listingId), any(), any())).thenAnswer(invocation -> http(
                ListingPriceQuoteResponse.builder().basePrice(new BigDecimal("1000000"))
                        .totalPrice(new BigDecimal("1000000")).build()));
    }

    private <T> T http(T answer) {
        connectionsHeldDuringHttp.add(dataSource.getHikariPoolMXBean().getActiveConnections());
        return answer;
    }

    private RequestPostProcessor as(UUID subject, String role) {
        return jwt().jwt(token -> token.subject(subject.toString())
                .claim("realm_access", Map.of("roles", List.of(role)))).authorities(AuthorityUtils.NO_AUTHORITIES);
    }

    private ResultActions checkout(String key, LocalDate from) throws Exception {
        var request = post("/").with(as(guestId, "GUEST")).contentType(MediaType.APPLICATION_JSON).content("""
                {"roomId":"%s","checkInDate":"%s","checkOutDate":"%s","currency":"VND","numberOfAdults":2}
                """.formatted(listingId, from, from.plusDays(2)));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request);
    }

    private List<Booking> guestBookings() {
        return bookings.findByGuestId(guestId);
    }

    private void expireHold(Booking booking) {
        booking.setExpiresAt(LocalDateTime.now(BookingService.BUSINESS_ZONE).minusSeconds(5));
        bookings.saveAndFlush(booking);
    }

    @Test
    void confirmingAnExpiredHoldAnswers409AndStillPersistsExpired() throws Exception {
        checkout(null, checkIn).andExpect(status().isCreated());
        Booking booking = guestBookings().getFirst();
        expireHold(booking);

        mockMvc.perform(post("/{id}/status", booking.getBookingId()).with(as(UUID.randomUUID(), "SERVICE_PAYMENT"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CONFIRMED\",\"paymentIntentId\":\"VNP1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CONFLICT"));

        assertThat(bookings.findById(booking.getBookingId()).orElseThrow().getStatus()).isEqualTo(BookingStatus.EXPIRED);
        verify(publisher).publish(eq("BOOKING_EXPIRED"), eq(guestId), eq("GUEST"), any());
    }

    @Test
    void checkoutHoldsNoConnectionDuringHttpCalls() throws Exception {
        checkout("no-connection", checkIn).andExpect(status().isCreated());
        assertThat(connectionsHeldDuringHttp).hasSize(3).containsOnly(0);
    }

    @Test
    void repeatedKeyReturnsTheSameHoldAndAnythingElseIs409() throws Exception {
        checkout("key-1", checkIn).andExpect(status().isCreated());
        Booking booking = guestBookings().getFirst();

        checkout("key-1", checkIn).andExpect(status().isCreated())
                .andExpect(jsonPath("$.bookingId").value(booking.getBookingId().toString()))
                .andExpect(jsonPath("$.totalAmount").value(1_000_000));
        checkout("key-1", checkIn.plusDays(5)).andExpect(status().isConflict());
        assertThat(guestBookings()).hasSize(1);
        verify(publisher).publish(eq("BOOKING_REQUEST_CREATED"), eq(guestId), eq("GUEST"), any());

        expireHold(booking);
        checkout("key-1", checkIn).andExpect(status().isConflict());
        checkout("key-2", checkIn).andExpect(status().isCreated());
    }

    @Test
    void databaseRejectsASecondBookingWithTheSameKey() throws Exception {
        checkout("unique", checkIn).andExpect(status().isCreated());
        Booking first = guestBookings().getFirst();
        Booking copy = Booking.builder().guestId(guestId).listingId(UUID.randomUUID()).idempotencyKey("unique")
                .checkInDate(first.getCheckInDate()).checkOutDate(first.getCheckOutDate()).currency("VND").build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bookings.saveAndFlush(copy))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void adminListsAndRetriesFailedRefundsAndBookingReportsUnsentRefund() throws Exception {
        checkout(null, checkIn).andExpect(status().isCreated());
        Booking booking = guestBookings().getFirst();
        booking.setStatus(BookingStatus.CANCELLED_BY_GUEST);
        bookings.saveAndFlush(booking);
        LocalDateTime later = LocalDateTime.now().plusDays(1);
        RefundOutbox row = refunds.saveAndFlush(RefundOutbox.builder().bookingId(booking.getBookingId())
                .amount(new BigDecimal("500000")).reason("GUEST_CANCELLATION").businessCause("CANCELLATION_QUOTE")
                .businessCauseId(UUID.randomUUID()).status(RefundOutbox.Status.FAILED).attempts(1).lastError("422")
                .nextAttemptAt(later).createdAt(LocalDateTime.now()).build());
        RequestPostProcessor admin = as(UUID.randomUUID(), "ADMIN");

        mockMvc.perform(get("/{id}", booking.getBookingId()).with(as(guestId, "GUEST")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasUnsentRefund").value(true));
        mockMvc.perform(get("/admin/refund-outbox").param("status", "FAILED").with(as(guestId, "GUEST")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/refund-outbox").param("status", "FAILED").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(row.getId().toString()))
                .andExpect(jsonPath("$.data[0].lastError").value("422"));
        mockMvc.perform(post("/admin/refund-outbox/{id}/retry", row.getId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.attempts").value(0));
        mockMvc.perform(post("/admin/refund-outbox/{id}/retry", row.getId()).with(admin))
                .andExpect(status().isConflict());

        row.setStatus(RefundOutbox.Status.SENT);
        refunds.saveAndFlush(row);
        mockMvc.perform(get("/{id}", booking.getBookingId()).with(as(guestId, "GUEST")))
                .andExpect(jsonPath("$.hasUnsentRefund").value(false));
        refunds.deleteAll();
    }
}
