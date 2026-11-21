package com.paymentservice.service;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B3 end-to-end on a real database: two refunds of 600k against a 1M payment arrive at the same
 * time; VNPAY is slow and only accepts them (PROCESSING). Only one may reach VNPAY.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:concurrentrefund;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;LOCK_TIMEOUT=20000")
@ActiveProfiles("test")
class ConcurrentRefundTest {
    @Autowired RefundService refundService;
    @Autowired PaymentRepository paymentRepository;
    @Autowired TransactionRepository transactionRepository;
    @MockitoBean VnpayService vnpayService;
    @MockitoBean PaymentEventPublisher paymentEventPublisher;
    @MockitoBean NotificationEventPublisher notificationEventPublisher;

    @Test
    void concurrentRefundsCannotExceedPaidAmount() throws Exception {
        UUID bookingId = UUID.randomUUID();
        paymentRepository.save(Payment.builder().bookingId(bookingId).guestId(UUID.randomUUID())
                .provider("VNPAY").merchantTransactionRef(UUID.randomUUID().toString()).amount(1_000_000L)
                .currency("vnd").status(PaymentStatus.PAID).providerCreatedAt(LocalDateTime.now()).build());
        transactionRepository.save(Transaction.builder().bookingId(bookingId).payerId(UUID.randomUUID())
                .payeeId(UUID.randomUUID()).transactionType("PAYMENT").amount(BigDecimal.valueOf(1_000_000))
                .currency("VND").status("COMPLETED").build());
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Thread.sleep(1_500); // slow gateway widens the race window
            return Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "05");
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            results.add(pool.submit(() -> {
                start.await();
                BookingRefundRequest request = new BookingRefundRequest();
                request.setRefundAmount(BigDecimal.valueOf(600_000));
                request.setRefundReason("cancel");
                request.setBusinessCause("COMPLAINT_DECISION");
                request.setBusinessCauseId(UUID.randomUUID());
                return refundService.processBookingRefund(bookingId, request);
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<?> result : results) {
            try {
                result.get(30, TimeUnit.SECONDS);
                succeeded++;
            } catch (java.util.concurrent.ExecutionException expected) {
                // the loser is rejected (over-refund) or, without the lock, fails late on @Version
            }
        }
        pool.shutdown();

        verify(vnpayService, times(1)).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(),
                any(), anyString(), anyString(), anyString());
        assertThat(succeeded).isEqualTo(1);
    }
}
