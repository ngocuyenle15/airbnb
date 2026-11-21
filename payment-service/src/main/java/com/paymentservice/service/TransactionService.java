package com.paymentservice.service;

import com.paymentservice.dto.response.TransactionResponse;
import com.paymentservice.entity.Transaction;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.TransactionMapper;
import com.paymentservice.repository.PaymentAuditLogRepository;
import com.paymentservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final PaymentAuditLogRepository auditLogRepository;
    private final TransactionMapper transactionMapper;

    // processPayment(...) was removed: it created a COMPLETED PAYMENT transaction from
    // client-supplied data without calling any gateway (review finding S4).
    // Payment transactions are created only by the VNPay checkout/IPN flow.

    /**
     * Update transaction status
     */
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public void updateTransactionStatus(UUID transactionId, String newStatus) {
        Transaction transaction = transactionRepository.findById(transactionId)
            .orElseThrow(() -> BusinessException.notFound("Transaction not found"));

        transaction.setStatus(newStatus);
        if ("COMPLETED".equals(newStatus) || "FAILED".equals(newStatus)) {
            transaction.setCompletedAt(LocalDateTime.now());
        }

        transactionRepository.save(transaction);
        log.info("Transaction {} status updated to: {}", transactionId, newStatus);
    }

    /**
     * Get transaction by ID
     */
    @Cacheable(cacheNames = "transaction", key = "#transactionId")
    public TransactionResponse getTransaction(UUID transactionId) {
        Transaction transaction = transactionRepository.findById(transactionId)
            .orElseThrow(() -> BusinessException.notFound("Transaction not found"));
        return transactionMapper.toResponse(transaction);
    }

    /**
     * Get all transactions for a booking
     */
    @Cacheable(cacheNames = "bookingTransactions", key = "#bookingId")
    public List<TransactionResponse> getBookingTransactions(UUID bookingId) {
        return transactionRepository.findByBookingId(bookingId)
            .stream()
            .map(transactionMapper::toResponse)
            .collect(Collectors.toList());
    }

    /**
     * Get all transactions for a user (payer)
     */
    @Cacheable(cacheNames = "userPaymentTransactions", key = "#userId")
    public List<TransactionResponse> getUserPaymentTransactions(UUID userId) {
        return transactionRepository.findByPayerId(userId)
            .stream()
            .map(transactionMapper::toResponse)
            .collect(Collectors.toList());
    }

    /**
     * Get all transactions for a user (payee - host)
     */
    @Cacheable(cacheNames = "userPayoutTransactions", key = "#userId")
    public List<TransactionResponse> getUserPayoutTransactions(UUID userId) {
        return transactionRepository.findByPayeeId(userId)
            .stream()
            .map(transactionMapper::toResponse)
            .collect(Collectors.toList());
    }
}
