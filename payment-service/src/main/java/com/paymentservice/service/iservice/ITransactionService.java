package com.paymentservice.service.iservice;

import com.paymentservice.dto.request.ProcessPaymentRequest;
import com.paymentservice.dto.response.TransactionResponse;

import java.util.List;
import java.util.UUID;

public interface ITransactionService {
    TransactionResponse processPayment(ProcessPaymentRequest request);

    void updateTransactionStatus(UUID transactionId, String newStatus);

    TransactionResponse getTransaction(UUID transactionId);

    List<TransactionResponse> getBookingTransactions(UUID bookingId);

    List<TransactionResponse> getUserPaymentTransactions(UUID userId);

    List<TransactionResponse> getUserPayoutTransactions(UUID userId);
}
