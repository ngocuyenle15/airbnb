package com.paymentservice.service;

import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the new locking / paging repository queries against the H2 test database, so a JPQL
 * mistake fails the build instead of the first scheduler run in production.
 */
@SpringBootTest
@ActiveProfiles("test")
class SchedulerRepositoryQueriesTest {
    @Autowired PaymentRepository paymentRepository;
    @Autowired RefundRepository refundRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired PayoutRepository payoutRepository;
    @Autowired TransactionTemplate transactionTemplate;

    private Payment payment(PaymentStatus status) {
        return paymentRepository.save(Payment.builder().bookingId(UUID.randomUUID()).provider("VNPAY")
                .merchantTransactionRef(UUID.randomUUID().toString()).amount(1_000_000L).currency("vnd")
                .status(status).build());
    }

    @Test
    void lockingAndPagingQueriesExecute() {
        Payment p1 = payment(PaymentStatus.PAYMENT_PENDING);
        Payment p2 = payment(PaymentStatus.PAYMENT_PENDING);
        payment(PaymentStatus.PAID);

        List<Payment> first = paymentRepository.findPageByStatusAndProvider(PaymentStatus.PAYMENT_PENDING,
                "VNPAY", PaymentReconciliationService.MIN_UUID, PageRequest.of(0, 1));
        assertThat(first).hasSize(1);
        List<Payment> second = paymentRepository.findPageByStatusAndProvider(PaymentStatus.PAYMENT_PENDING,
                "vnpay", first.getFirst().getId(), PageRequest.of(0, 10));
        assertThat(second).extracting(Payment::getId)
                .containsExactly(List.of(p1.getId(), p2.getId()).stream()
                        .filter(id -> !id.equals(first.getFirst().getId())).toArray(UUID[]::new));

        Transaction tx = transactionRepository.save(Transaction.builder().bookingId(p1.getBookingId())
                .payerId(UUID.randomUUID()).payeeId(UUID.randomUUID()).transactionType("PAYMENT")
                .amount(BigDecimal.valueOf(1_000_000)).currency("VND").status("COMPLETED").build());
        for (RefundStatus status : RefundStatus.values()) {
            refundRepository.save(Refund.builder().originalTransaction(tx).refundAmount(BigDecimal.valueOf(100_000))
                    .refundType("PARTIAL").refundReason("r").status(status)
                    .businessCause(RefundBusinessCause.CANCELLATION_QUOTE).businessCauseId(UUID.randomUUID()).build());
        }
        assertThat(refundRepository.sumRefundAmountByBookingIdAndStatusIn(p1.getBookingId(),
                List.of(RefundStatus.PENDING, RefundStatus.PROCESSING))).isEqualByComparingTo("200000");
        assertThat(refundRepository.sumRefundAmountByBookingIdAndStatusIn(UUID.randomUUID(),
                List.of(RefundStatus.PENDING))).isEqualByComparingTo("0");
        List<Refund> processing = refundRepository.findPageByStatus(RefundStatus.PROCESSING,
                PaymentReconciliationService.MIN_UUID, PageRequest.of(0, 10));
        assertThat(processing).hasSize(1);
        assertThat(processing.getFirst().getOriginalTransaction().getBookingId()).isEqualTo(p1.getBookingId());

        payoutRepository.save(Payout.builder().hostId(UUID.randomUUID()).bookingId(p1.getBookingId())
                .payoutAmount(BigDecimal.ONE).platformFee(BigDecimal.ONE).hostEarnings(BigDecimal.ONE)
                .currency("VND").payoutMethod("MANUAL_BANK_TRANSFER").status(PayoutStatus.PENDING_CHECKIN)
                .scheduledAt(LocalDateTime.now().minusMinutes(1)).createdAt(LocalDateTime.now()).build());

        transactionTemplate.executeWithoutResult(status -> {
            assertThat(paymentRepository.findByBookingIdForUpdate(p1.getBookingId())).isPresent();
            assertThat(paymentRepository.findByMerchantTransactionRefForUpdate(p1.getMerchantTransactionRef())).isPresent();
            assertThat(paymentRepository.findByIdForUpdate(p1.getId())).isPresent();
            assertThat(payoutRepository.findDueForProcessing(LocalDateTime.now(), PageRequest.of(0, 5))).hasSize(1);
        });
    }
}
